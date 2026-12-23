package org.dynamisengine.burrtoken;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.dynamisengine.burrtoken.TokenizerFailure.Code.*;

/**
 * Immutable document chunking policy. Chunks refer to the original input and retain no text.
 * Each range can be encoded independently using the supplied options. Overlap is a ceiling
 * measured on the shared source substring without automatic BOS.
 */
public final class TokenChunker {
    public enum Boundary { TOKEN, SENTENCE, PARAGRAPH }

    /** Half-open source offsets. Byte positions are absolute for array slices.
     * UTF-16 and Unicode scalar positions are relative to the supplied document. */
    public record Chunk(int byteStart, int byteEnd, int utf16Start, int utf16End,
                        int scalarStart, int scalarEnd, int tokens, int overlapTokens) {}

    private static final Pattern PARAGRAPH = Pattern.compile("\\x{2029}|(?>\\R)(?:\\h*+(?>\\R))++");
    private final Tokenizer tokenizer;
    private final int max, overlap;
    private final Boundary boundary;
    private final EncodeOptions options, content;

    TokenChunker(Tokenizer tokenizer, int max, int overlap, Boundary boundary, EncodeOptions options) {
        if (max < 1 || overlap < 0 || overlap >= max)
            throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Require 0 <= overlap < maxTokens");
        this.tokenizer = tokenizer;
        this.max = max;
        this.overlap = overlap;
        this.boundary = Objects.requireNonNull(boundary);
        this.options = TokenAlignment.lossless(Objects.requireNonNull(options));
        content = new EncodeOptions(false, options.parseSpecial());
    }

    public List<Chunk> split(String source) {
        int[] ids = tokenizer.encode(source, options);
        return split(source, 0, ids);
    }

    public List<Chunk> splitUtf8(byte[] bytes, int offset, int length) {
        int[] ids = tokenizer.encodeUtf8(bytes, offset, length, options);
        String source = Tokenizer.strictText(bytes, offset, length);
        try {
            return split(source, offset, ids);
        } catch (InvalidArgument bad) {
            if (bad.unit() != TokenizerFailure.Unit.UTF16_INDEX) throw bad;
            int at = source.substring(0, Math.toIntExact(bad.position())).getBytes(UTF_8).length;
            throw new InvalidArgument(bad.code(), TokenizerFailure.Unit.UTF8_INDEX, at, bad.getMessage());
        }
    }

    private List<Chunk> split(String source, int offset, int[] ids) {
        if (source.isEmpty()) return List.of();
        if (ids.length <= max) {
            int end = Math.addExact(offset, source.getBytes(UTF_8).length);
            return List.of(new Chunk(offset, end, 0, source.length(), 0, source.codePointCount(0, source.length()),
                    ids.length, 0));
        }
        var encoder = tokenizer.newBatchEncoder();
        try {
            return new Document(source, offset, ids, encoder).split();
        } finally {
            encoder.clear();
        }
    }

    private static BitSet boundaries(BreakIterator iterator, String source) {
        var result = new BitSet();
        iterator.setText(source);
        for (int at = iterator.first(); at != BreakIterator.DONE; at = iterator.next()) result.set(at);
        return result;
    }

    private final class Document {
        private final String source;
        private final TokenEncoder encoder;
        private final int[] cuts, bytes, scalars, hints;
        private final BitSet paragraphs = new BitSet(), sentences;
        private final int last;

        Document(String source, int offset, int[] ids, TokenEncoder encoder) {
            this.source = source;
            this.encoder = encoder;
            var safe = boundaries(BreakIterator.getCharacterInstance(Locale.ROOT), source);
            // Protect literal spellings conservatively, including overlapping occurrences.
            var seen = new HashSet<String>();
            for (int id : ids) {
                String literal = tokenizer.activeLiteral(id, options.parseSpecial());
                if (literal == null || literal.length() < 2 || !seen.add(literal)) continue;
                for (int at = source.indexOf(literal); at >= 0; at = source.indexOf(literal, at + 1))
                    safe.clear(at + 1, at + literal.length());
            }
            cuts = safe.stream().toArray();
            last = cuts.length - 1;
            bytes = new int[cuts.length];
            scalars = new int[cuts.length];
            bytes[0] = offset;
            for (int i = 1; i <= last; i++) {
                int size = bytes[i - 1], count = scalars[i - 1];
                for (int at = cuts[i - 1]; at < cuts[i]; count++) {
                    int cp = source.codePointAt(at);
                    size = Math.addExact(size, cp < 128 ? 1 : cp < 2048 ? 2 : cp < 65536 ? 3 : 4);
                    at += Character.charCount(cp);
                }
                bytes[i] = size;
                scalars[i] = count;
            }
            hints = tokenEnds(ids, offset);
            sentences = boundary == Boundary.TOKEN ? new BitSet()
                    : boundaries(BreakIterator.getSentenceInstance(Locale.ROOT), source);
            sentences.and(safe);
            if (boundary == Boundary.PARAGRAPH) {
                var matcher = PARAGRAPH.matcher(source);
                while (matcher.find()) if (safe.get(matcher.end())) paragraphs.set(matcher.end());
            }
        }

        // Reuse the private ID buffer for candidate byte ends. These estimates never
        // establish source offsets. Normalization can change even equal-length text.
        private int[] tokenEnds(int[] ids, int offset) {
            if (tokenizer.addsSpacePrefix()) return null;
            int cursor = offset;
            for (int i = 0; i < ids.length; i++) {
                if (i != 0 || !options.addBos()) {
                    int width = tokenizer.tokenBytes(ids[i], true).length;
                    if (width == 0 || width > bytes[last] - cursor) return null;
                    cursor += width;
                }
                ids[i] = cursor;
            }
            return cursor == bytes[last] ? ids : null;
        }

        private int estimate(int start, int previous) {
            if (hints != null) {
                int index = Arrays.binarySearch(hints, bytes[start]);
                int next = index < 0 ? -index - 1 : index + 1;
                long target = (long) next + max - (options.addBos() ? 1 : 0) - 1;
                if (target >= next) {
                    int at = Arrays.binarySearch(bytes, hints[(int) Math.min(target, hints.length - 1)]);
                    int candidate = at < 0 ? -at - 2 : at;
                    if (candidate > previous) return candidate;
                }
            }
            return previous + (int) Math.min(last - previous, 4L * max);
        }

        private int count(int start, int end, EncodeOptions flags) {
            try {
                return encoder.count(source.substring(cuts[start], cuts[end]), flags);
            } catch (InvalidArgument bad) {
                if (bad.unit() != TokenizerFailure.Unit.UTF16_INDEX) throw bad;
                throw new InvalidArgument(bad.code(), bad.unit(), cuts[start] + bad.position(), bad.getMessage());
            }
        }

        // Probe a bounded region first. A merge can make a longer substring cheaper.
        // Only measured candidates are accepted. The result need not be the longest fit.
        private int fit(int start, int previous) {
            int low = previous;
            int high = estimate(start, previous);
            while (true) {
                int measured = count(start, high, options);
                if (measured > max) break;
                if (measured == max) return high;
                low = high;
                if (low == last) return last;
                high = low + Math.min(last - low, low - start);
            }
            while (high - low > 1) {
                int mid = low + (high - low) / 2;
                if (count(start, mid, options) <= max) low = mid;
                else high = mid;
            }
            return low;
        }

        private int preferred(BitSet ends, int start, int previous, int limit) {
            int utf16 = ends.previousSetBit(cuts[limit]);
            if (utf16 <= cuts[previous]) return -1;
            int at = Arrays.binarySearch(cuts, utf16);
            return count(start, at, options) <= max ? at : -1;
        }

        private int overlapStart(int start, int end) {
            if (overlap == 0) return end;
            int low = start, high = end;
            while (high - low > 1) {
                int mid = low + (high - low) / 2;
                if (count(mid, end, content) <= overlap) high = mid;
                else low = mid;
            }
            return high;
        }

        List<Chunk> split() {
            var result = new ArrayList<Chunk>();
            int start = 0, previous = 0;
            while (previous < last) {
                int end = fit(start, previous);
                if (end == previous && start < previous) {
                    start = previous;
                    end = fit(start, previous);
                }
                if (end == previous)
                    throw new InvalidArgument(LIMIT_EXCEEDED, TokenizerFailure.Unit.UTF16_INDEX, cuts[previous],
                            "No complete source unit fits the token budget");
                if (end != last && boundary != Boundary.TOKEN) {
                    int preferred = preferred(paragraphs, start, previous, end);
                    if (preferred < 0) preferred = preferred(sentences, start, previous, end);
                    if (preferred > 0) end = preferred;
                }
                int shared = start == previous ? 0 : count(start, previous, content);
                int tokens = count(start, end, options);
                result.add(new Chunk(bytes[start], bytes[end], cuts[start], cuts[end],
                        scalars[start], scalars[end], tokens, shared));
                if (end == last) break;
                start = overlapStart(start, end);
                previous = end;
            }
            return List.copyOf(result);
        }
    }
}
