package org.dynamisengine.burrtoken;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.regex.Matcher;

import static org.dynamisengine.burrtoken.TokenizerFailure.Code.*;
import static org.dynamisengine.burrtoken.TokenizerFailure.Unit.*;

/**
 * Byte-level BPE for the families in {@link Profile}, copying llama.cpp b12977 (llama-vocab.cpp and unicode.cpp): its
 * special tokens, its splitting and its merge loop. It is the correct path for every family it serves, and the reference
 * that a faster path for a family must match.
 */
final class GeneralEncoder {
    static final int NORMAL = 1, UNKNOWN = 2, CONTROL = 3, USER_DEFINED = 4, UNUSED = 5;

    final Profile profile;
    final String[] tokens;
    /** Token types after llama.cpp's own changes by name. */
    final int[] types;
    final Map<String, Integer> ids;
    final Set<Integer> endOfGeneration = new HashSet<>();
    private final int[] byteIds = new int[256];
    /** Bytes that have no token and can occur in UTF-8 text: any at all, and any from 0x80 up. */
    private final boolean anyMissing, wideMissing;
    private final Map<Long, Integer> ranks;
    private final int[] merged;
    /** Control, unknown and user-defined tokens, longest first. */
    private final int[] specials;
    private final byte[][] specialText;

    private static final char[] BYTE_CHARS = new char[256];
    static {
        int extra = 256;
        for (int b = 0; b < 256; b++) {
            boolean printed = (b >= 33 && b <= 126) || (b >= 161 && b <= 172) || b >= 174;
            BYTE_CHARS[b] = (char) (printed ? b : extra++);
        }
    }

    // llama.cpp, "auto-detect special tokens by text": a group with a key applies only when the file does not name that
    // token itself; Burr's definitions never do. The last group applies always.
    private static final String[][] NAMED = {
            {"eot", "<|eot_id|>", "<|im_end|>", "<|end|>", "<end_of_turn>", "<|endoftext|>", "<|end_of_text|>", "<EOT>",
                    "_<EOT>", "[EOT]", "<｜end▁of▁sentence｜>", "<end_of_utterance>"},
            {"eom", "<|eom_id|>"},
            {"fim_pre", "<|fim_prefix|>", "<fim-prefix>", "<fim_prefix>", "<｜fim▁begin｜>", "<PRE>",
                    "▁<PRE>", "<|code_prefix|>", "<|prefix|>", "<|plamo:fim_prefix|>"},
            {"fim_suf", "<|fim_suffix|>", "<fim-suffix>", "<fim_suffix>", "<｜fim▁hole｜>", "<SUF>",
                    "▁<SUF>", "<|code_suffix|>", "<|suffix|>", "<|plamo:fim_suffix|>"},
            {"fim_mid", "<|fim_middle|>", "<fim-middle>", "<fim_middle>", "<｜fim▁end｜>", "<MID>",
                    "▁<MID>", "<|code_middle|>", "<|middle|>", "<|plamo:fim_middle|>"},
            {"fim_pad", "<|fim_pad|>", "<fim-pad>", "<fim_pad>", "<PAD>", "[PAD]"},
            {"fim_rep", "<|fim_repo|>", "<|repo_name|>", "<fim-repo>", "<REPO>", "<reponame>"},
            {"fim_sep", "<|file_sep|>", "<|plamo:file_separator|>"},
            {null, "<|eot_id|>", "<|eot|>", "<|im_end|>", "<|end|>", "<|return|>", "<|call|>", "<|flush|>", "<|calls|>",
                    "<end_of_turn>", "<|endoftext|>", "</s>", "<|eom_id|>", "<EOT>", "_<EOT>", "[EOT]", "[EOS]",
                    "<|end_of_text|>", "<end_of_utterance>", "<eos>", "<turn|>", "<|tool_response>",
                    "<｜end▁of▁sentence｜>", "[e~[", "<|ifm|im_end|>"}};

    GeneralEncoder(Profile profile, String[] tokens, int[] givenTypes, String[] merges, int eos) {
        this.profile = profile;
        this.tokens = tokens;
        types = givenTypes.clone();
        ids = HashMap.newHashMap(tokens.length);
        for (int i = 0; i < tokens.length; i++) {
            if (ids.put(tokens[i], i) != null) throw new InvalidArgument(INVALID_DEFINITION, TOKEN_INDEX, i, "Duplicate vocabulary piece");
            if (types[i] < NORMAL || types[i] > UNUSED) throw new InvalidArgument(UNSUPPORTED_RULE, TOKEN_INDEX, i, "Unsupported token type");
            if (types[i] == NORMAL) {
                for (int j = 0; j < tokens[i].length(); j++) {
                    if (byteOf(tokens[i].charAt(j)) < 0) throw new InvalidArgument(INVALID_DEFINITION, TOKEN_INDEX, i, "Malformed byte-level token");
                }
            }
        }
        if (eos >= 0) endOfGeneration.add(eos);
        // A custom definition's types are the application's own; only GGUF-style families promote tokens by name.
        if (profile.unicodeSplit == null && profile != Profile.JSON_GPT2 && !profile.custom) applyGgufNames();
        for (int b = 0; b < 256; b++) {
            Integer id = ids.get(String.valueOf(BYTE_CHARS[b]));
            byteIds[b] = id != null && types[id] == NORMAL ? id : -1;
        }
        boolean any = false, wide = false;
        for (int b = 0; b < 256; b++) {
            if (byteIds[b] >= 0) continue;
            any |= b < 0x80 || (b <= 0xbf || b >= 0xc2 && b <= 0xf4);
            wide |= b >= 0x80 && (b <= 0xbf || b >= 0xc2 && b <= 0xf4);
        }
        anyMissing = any;
        wideMissing = wide;
        if (profile.normalization != null && anyMissing)
            throw new InvalidArgument(INVALID_DEFINITION, "Normalization requires complete UTF-8 byte coverage");
        ranks = HashMap.newHashMap(merges.length);
        merged = new int[merges.length];
        for (int rank = 0; rank < merges.length; rank++) {
            String rule = merges[rank];
            int space = rule.indexOf(' ', 1);
            if (space < 0 || space == rule.length() - 1) throw new InvalidArgument(INVALID_DEFINITION, MERGE_RANK, rank, "Malformed merge");
            // llama.cpp merges text and never checks a token's type, so a merge may reach a token it promoted by name.
            Integer a = ids.get(rule.substring(0, space)), b = ids.get(rule.substring(space + 1)), ab = ids.get(rule.substring(0, space) + rule.substring(space + 1));
            if (a == null || b == null || ab == null) throw new InvalidArgument(INVALID_DEFINITION, MERGE_RANK, rank, "Unresolved byte-level vocabulary component");
            if (ranks.putIfAbsent(pair(a, b), rank) != null) throw new InvalidArgument(INVALID_DEFINITION, MERGE_RANK, rank, "Duplicate merge");
            merged[rank] = ab;
        }
        var special = new ArrayList<Integer>();
        for (int i = 0; i < tokens.length; i++) if (types[i] == CONTROL || types[i] == UNKNOWN || types[i] == USER_DEFINED) special.add(i);
        special.sort((x, y) -> {
            int length = Integer.compare(tokens[y].getBytes(StandardCharsets.UTF_8).length, tokens[x].getBytes(StandardCharsets.UTF_8).length);
            return length != 0 ? length : Integer.compare(x, y);
        });
        specials = special.stream().mapToInt(Integer::intValue).toArray();
        specialText = new byte[specials.length][];
        for (int i = 0; i < specials.length; i++) specialText[i] = tokens[specials[i]].getBytes(StandardCharsets.UTF_8);
    }

    boolean supportsSessionPrefix(boolean parseSpecial) {
        if (profile != Profile.JSON_GPT2 && !Profile.GENERAL.containsValue(profile)) return false;
        for (int id : specials) {
            if (!parseSpecial && types[id] != USER_DEFINED) continue;
            if (tokens[id].indexOf(' ') >= 0 || tokens[id].indexOf('\n') >= 0) return false;
        }
        return true;
    }

    private void applyGgufNames() {
        for (String[] group : NAMED) {
            var present = new ArrayList<Integer>();
            for (int k = 1; k < group.length; k++) {
                Integer id = ids.get(group[k]);
                if (id != null) present.add(id);
            }
            boolean ends = group[0] == null || List.of("eot", "eom", "fim_pad", "fim_rep", "fim_sep").contains(group[0]);
            // Every name of the eot group is also in the last group, so only the other keyed groups can differ.
            boolean keyed = group[0] != null && !group[0].equals("eot");
            if (keyed && present.size() > 1 && (ends || present.stream().anyMatch(id -> types[id] != CONTROL))) {
                // llama.cpp takes whichever spelling it meets first in a hash map, which cannot be reproduced.
                throw new InvalidArgument(UNSUPPORTED_RULE, TOKEN_INDEX, present.get(1), "Two special token spellings of one kind");
            }
            for (int id : present) {
                types[id] = CONTROL;
                if (ends) endOfGeneration.add(id);
            }
        }
        for (String name : List.of("<|channel|>", "<|message|>", "<|start|>", "<|constrain|>")) {
            Integer id = ids.get(name);
            if (id != null) types[id] = USER_DEFINED;
        }
        Integer end = ids.get("<|end|>"), slashS = ids.get("</s>");
        if (end != null && endOfGeneration.contains(end)
                && ((ids.containsKey("<|return|>") && ids.containsKey("<|call|>"))
                    || (ids.containsKey("<|calls|>") && ids.containsKey("<|flush|>")))) {
            endOfGeneration.remove(end);
            types[end] = USER_DEFINED;
        }
        Integer plamoEnd = ids.get("<|plamo:eos|>");
        if (slashS != null && endOfGeneration.contains(slashS) && (ids.containsKey("<rfl:parameter name=\"")
                || ids.containsKey("<|tool_response>") || (plamoEnd != null && endOfGeneration.contains(plamoEnd)))) {
            endOfGeneration.remove(slashS);
            types[slashS] = NORMAL;
        }
    }

    static int byteOf(char c) {
        if (c < 256 && BYTE_CHARS[c] == c) return c;
        if (c >= 256 && c < 512) for (int b = 0; b < 256; b++) if (BYTE_CHARS[b] == c) return b;
        return -1;
    }

    /** Raw bytes of a token, as llama.cpp's token_to_piece gives them for a byte-level vocabulary. */
    byte[] tokenBytes(int token, boolean renderSpecial) {
        return switch (types[token]) {
            case CONTROL, UNKNOWN -> renderSpecial ? tokens[token].getBytes(StandardCharsets.UTF_8) : new byte[0];
            case USER_DEFINED -> tokens[token].getBytes(StandardCharsets.UTF_8);
            case NORMAL -> {
                String piece = tokens[token];
                byte[] bytes = new byte[piece.length()];
                for (int j = 0; j < bytes.length; j++) bytes[j] = (byte) byteOf(piece.charAt(j));
                yield bytes;
            }
            default -> new byte[0];
        };
    }

    int[] encode(String text, int bos, EncodeOptions options) { return encode(text, bos, options, null); }

    /**
     * Encode, giving ordinary text to {@code packed} when there is one. Text with a byte that has no token goes through
     * this path's own merging, which refuses or drops it.
     */
    int[] encode(String text, int bos, EncodeOptions options, PackedEncoder packed) {
        var out = process(text, bos, options, packed, false);
        return packed == null ? out.toArray() : packed.result();
    }

    int count(String text, int bos, EncodeOptions options, PackedEncoder packed) {
        var out = process(text, bos, options, packed, true);
        return packed == null ? out.size : packed.count();
    }

    private IntList process(String text, int bos, EncodeOptions options, PackedEncoder packed, boolean countOnly) {
        if (options.addBos() && bos < 0) throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Missing BOS");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isHighSurrogate(c) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) i++;
            else if (Character.isSurrogate(c)) throw new InvalidArgument(MALFORMED_INPUT, UTF16_INDEX, i, "Unpaired UTF-16 surrogate");
        }
        // Fragments as [start, end, token]: a token of -1 is ordinary text.
        var fragments = new ArrayList<int[]>();
        if (!text.isEmpty()) fragments.add(new int[] {0, text.length(), -1});
        for (int s = 0; s < specials.length; s++) {
            int id = specials[s];
            if (!options.parseSpecial() && types[id] != USER_DEFINED) continue;
            String name = tokens[id];
            var next = new ArrayList<int[]>(fragments.size() + 4);
            for (int[] f : fragments) {
                if (f[2] >= 0) { next.add(f); continue; }
                int from = f[0], at;
                while ((at = text.indexOf(name, from, f[1])) >= 0) {
                    if (at > from) next.add(new int[] {from, at, -1});
                    next.add(new int[] {at, at + name.length(), id});
                    from = at + name.length();
                }
                if (from < f[1]) next.add(new int[] {from, f[1], -1});
            }
            fragments = next;
        }
        if (packed != null) {
            packed.begin();
            if (options.addBos()) packed.append(bos);
            for (int[] f : fragments) {
                if (f[2] >= 0) packed.append(f[2]);
                else if (!missingIn(text, f[0], f[1])) packed.append(text.substring(f[0], f[1]));
                else {
                    var ids = new IntList(16);
                    ordinary(text, f[0], f[1], options.skipMissingBytes(), ids);
                    for (int i = 0; i < ids.size; i++) packed.append(ids.items[i]);
                }
            }
            return null;
        }
        var out = countOnly ? new IntList() : new IntList(text.length() / 3 + 16);
        if (options.addBos()) out.add(bos);
        for (int[] f : fragments) {
            if (f[2] >= 0) out.add(f[2]);
            else ordinary(text, f[0], f[1], options.skipMissingBytes(), out);
        }
        return out;
    }

    /** Packed GPT-2, SmolLM2, Qwen2 and GPT-OSS. Match specials by priority across the entire slice,
     * including user-defined tokens when control parsing is off. A valid UTF-8 spelling
     * cannot start at a continuation byte or end inside a valid scalar. */
    void encodeUtf8(PackedEncoder packed, byte[] input, int offset, int length, int bos, EncodeOptions options) {
        packed.begin();
        int end = offset + length;
        // Malformed input takes precedence over missing BOS or an unrepresentable byte.
        // Ordinary complete slices are validated while the packed encoder consumes them.
        boolean missing = anyMissing && firstMissing(input, offset, end) < end;
        if (missing || options.addBos() && bos < 0) {
            int n = packed.loadUtf8(input, offset, length);
            if (n < 0) Tokenizer.malformedAt(-1 - n, offset);
            if (options.addBos() && bos < 0) throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Missing BOS");
        }
        if (options.addBos()) packed.append(bos);
        var fragments = splitSpecials(input, offset, end, options.parseSpecial());
        if (fragments == null) {
            ordinaryUtf8(packed, input, offset, offset, end, missing, options.skipMissingBytes());
            return;
        }
        for (int[] f : fragments) {
            if (f[2] >= 0) packed.append(f[2]);
            else ordinaryUtf8(packed, input, offset, f[0], f[1], missing, options.skipMissingBytes());
        }
    }

    // Keep ordinary input allocation-free here. Later spellings cannot consume an earlier match.
    private ArrayList<int[]> splitSpecials(byte[] input, int start, int end, boolean parse) {
        ArrayList<int[]> parts = null;
        for (int s = 0; s < specials.length; s++) {
            int id = specials[s];
            if (!parse && types[id] != USER_DEFINED) continue;
            byte[] name = specialText[s];
            ArrayList<int[]> next = null;
            int count = parts == null ? 1 : parts.size();
            for (int i = 0; i < count; i++) {
                var part = parts == null ? null : parts.get(i);
                int from = part == null ? start : part[0], to = part == null ? end : part[1];
                if (part == null || part[2] < 0) {
                    for (int at = from; at <= to - name.length;) {
                        if (input[at] != name[0] || !Arrays.equals(input, at, at + name.length, name, 0, name.length)) {
                            at++;
                            continue;
                        }
                        if (next == null) {
                            next = new ArrayList<>();
                            if (i > 0) next.addAll(parts.subList(0, i));
                        }
                        if (at > from) next.add(new int[]{from, at, -1});
                        next.add(new int[]{at, at + name.length, id});
                        at += name.length;
                        from = at;
                    }
                }
                if (next != null && from < to)
                    next.add(part != null && from == part[0] ? part : new int[]{from, to, -1});
            }
            if (next != null) parts = next;
        }
        return parts;
    }

    private int firstMissing(byte[] bytes, int from, int end) {
        while (from < end && byteIds[bytes[from] & 255] >= 0) from++;
        return from;
    }

    private void ordinaryUtf8(PackedEncoder packed, byte[] bytes, int offset, int from, int end,
                              boolean missing, boolean skip) {
        int at = missing ? firstMissing(bytes, from, end) : end;
        if (at == end) {
            Tokenizer.malformedAt(packed.appendUtf8(bytes, from, end - from), offset);
            return;
        }
        if (!skip) {
            int scalar = at;
            while ((bytes[scalar] & 0xc0) == 0x80) scalar--;
            throw new InvalidArgument(UNREPRESENTABLE_INPUT, UTF8_INDEX, scalar - offset,
                    "The vocabulary has no token for byte 0x" + Integer.toHexString(bytes[at] & 255));
        }
        // Split before dropping bytes. A missing byte blocks merges across its position.
        while (from < end) {
            int stop = switch (profile.packed) {
                case PackedEncoder.QWEN2_RULES -> PackedEncoder.qwenEnd(bytes, from, end);
                case PackedEncoder.OSS_RULES -> PackedEncoder.ossEnd(bytes, from, end, false);
                default -> PackedEncoder.gptEnd(bytes, from, end, profile.packed == PackedEncoder.SMOLLM_RULES);
            };
            for (int id : merge(Arrays.copyOfRange(bytes, from, stop))) if (id >= 0) packed.append(id);
            from = stop;
        }
    }

    /** Whether the UTF-8 form of this text, already checked for surrogates, has a byte with no token. */
    private boolean missingIn(String text, int from, int to) {
        if (!anyMissing) return false;
        for (int i = from; i < to; i++) {
            char c = text.charAt(i);
            if (c < 0x80) {
                if (byteIds[c] < 0) return true;
            } else if (wideMissing) {
                int cp = text.codePointAt(i);
                if (cp > 0xffff) i++;
                byte[] bytes = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8);
                for (byte b : bytes) if (byteIds[b & 255] < 0) return true;
            }
        }
        return false;
    }

    /**
     * Whether merging the bytes of every normal token gives that token. The packed encoder looks up a whole piece before
     * it merges, which gives llama.cpp's IDs for a family without whole-word lookup only when this holds.
     */
    boolean mergesReachEveryToken() {
        for (int t = 0; t < tokens.length; t++) {
            if (types[t] != NORMAL) continue;
            byte[] bytes = tokenBytes(t, false);
            int[] ids = merge(bytes);
            if (ids.length != 1 || ids[0] != t) {
                boolean missing = false;
                for (int id : ids) missing |= id < 0;
                if (!missing) return false;
            }
        }
        return true;
    }

    /** Split as llama.cpp's unicode_regex_split, then merge each word. */
    private void ordinary(String text, int first, int last, boolean skipMissing, IntList out) {
        String part = text.substring(first, last);
        if (profile.unsplit) {
            if (profile.normalization != null) part = java.text.Normalizer.normalize(part, profile.normalization);
            unicodeWord(part, 0, part.length(), first, skipMissing, out);
            return;
        }
        if (profile.splitter != null) {
            if (profile.normalization != null) part = java.text.Normalizer.normalize(part, profile.normalization);
            if (part.isEmpty()) return;
            int[] ends = pieceEnds(part);
            for (int i = 0, start = 0; i < ends.length; start = ends[i++]) {
                unicodeWord(part, start, ends[i], first, skipMissing, out);
            }
            return;
        }
        if (profile.unicodeSplit != null) {
            if (profile.normalization != null) part = java.text.Normalizer.normalize(part, profile.normalization);
            Matcher matcher = profile.unicodeSplit.matcher(part);
            int start = 0;
            while (matcher.find()) {
                // A custom expression's empty matches, and any match that would divide a surrogate pair, are ignored, so
                // every piece holds whole characters. The Hugging Face profiles never produce either.
                if (profile.custom && (matcher.end() == matcher.start() || insidePair(part, matcher.start())
                        || insidePair(part, matcher.end()))) continue;
                if (matcher.start() > start) unicodeWord(part, start, matcher.start(), first, skipMissing, out);
                unicodeWord(part, matcher.start(), matcher.end(), first, skipMissing, out);
                start = matcher.end();
            }
            if (start < part.length()) unicodeWord(part, start, part.length(), first, skipMissing, out);
            return;
        }
        // Only a custom family profile has both llama.cpp rules and normalization. Normalization needs every byte, so no
        // position below is ever reported against the normalized text.
        if (profile.normalization != null) part = java.text.Normalizer.normalize(part, profile.normalization);
        int[] cps = part.codePoints().toArray();
        int[] charAt = new int[cps.length + 1];
        char[] standIn = new char[cps.length];
        var wide = new StringBuilder(part.length());
        int[] wideAt = new int[cps.length + 1];
        for (int i = 0, at = 0; i < cps.length; i++) {
            charAt[i] = first + at;
            at += Character.charCount(cps[i]);
            standIn[i] = Profile.standIn(cps[i]);
            wideAt[i] = wide.length();
            if (standIn[i] == '\u000B' && cps[i] >= 128) wide.append('\u000B'); else wide.appendCodePoint(cps[i]);
        }
        charAt[cps.length] = last;
        wideAt[cps.length] = wide.length();
        CharSequence classes = new String(standIn);
        int[] offsets = {cps.length};
        int count = 1;
        for (Profile.Rule rule : profile.compiled) {
            CharSequence subject = rule.classes() ? classes : wide;
            Matcher m = rule.pattern().matcher(subject);
            int[] next = new int[Math.max(16, count * 2)];
            int size = 0, start = 0;
            for (int o = 0; o < count; o++) {
                int length = offsets[o];
                int from = rule.classes() ? start : wideAt[start], to = rule.classes() ? start + length : wideAt[start + length];
                m.region(from, to);
                int done = 0;
                while (m.find()) {
                    int ms = codePoint(rule.classes(), wideAt, m.start()) - start, me = codePoint(rule.classes(), wideAt, m.end()) - start;
                    if (size + 2 > next.length) next = Arrays.copyOf(next, next.length * 2);
                    if (ms > done) next[size++] = ms - done;
                    next[size++] = me - ms;
                    done = me;
                }
                if (done < length) {
                    if (size + 1 > next.length) next = Arrays.copyOf(next, next.length * 2);
                    next[size++] = length - done;
                }
                start += length;
            }
            offsets = next;
            count = size;
        }
        for (int o = 0, start = 0; o < count; start += offsets[o++]) {
            if (offsets[o] > 0) word(cps, start, start + offsets[o], charAt, skipMissing, out);
        }
    }

    /**
     * Calls the application's splitting function and checks its pieces before any is encoded: nonempty, whole
     * characters, and together the text in order.
     */
    private int[] pieceEnds(String part) {
        List<String> result = profile.splitter.apply(part);
        if (result == null) throw new InvalidArgument(INVALID_DEFINITION, "The splitting function returned no pieces");
        Object[] pieces = result.toArray();
        int[] ends = new int[pieces.length];
        int at = 0;
        for (int i = 0; i < pieces.length; i++) {
            if (!(pieces[i] instanceof String piece) || piece.isEmpty() || !part.startsWith(piece, at)
                    || insidePair(part, at + piece.length())) {
                throw new InvalidArgument(INVALID_DEFINITION, "Splitting function piece " + i
                        + " is empty, divides a character or does not continue the text");
            }
            at += piece.length();
            ends[i] = at;
        }
        if (at != part.length()) throw new InvalidArgument(INVALID_DEFINITION, "The splitting function omitted text");
        return ends;
    }

    private static boolean insidePair(String text, int index) {
        return index > 0 && index < text.length() && Character.isHighSurrogate(text.charAt(index - 1))
                && Character.isLowSurrogate(text.charAt(index));
    }

    private void unicodeWord(String part, int start, int end, int offset, boolean skipMissing, IntList out) {
        int[] cps = part.substring(start, end).codePoints().toArray();
        int[] positions = null;
        if (anyMissing) {
            positions = new int[cps.length];
            for (int i = 0, at = offset + start; i < cps.length; i++) {
                positions[i] = at;
                at += Character.charCount(cps[i]);
            }
        }
        word(cps, 0, cps.length, positions, skipMissing, out);
    }

    private static int codePoint(boolean classes, int[] wideAt, int index) {
        if (classes) return index;
        int i = Arrays.binarySearch(wideAt, index);
        return i >= 0 ? i : -i - 1;
    }

    private void word(int[] cps, int first, int last, int[] charAt, boolean skipMissing, IntList out) {
        byte[] bytes = new String(cps, first, last - first).getBytes(StandardCharsets.UTF_8);
        int n = bytes.length;
        if (profile.wholeWords) {
            char[] glyphs = new char[n];
            for (int i = 0; i < n; i++) glyphs[i] = BYTE_CHARS[bytes[i] & 255];
            Integer whole = ids.get(new String(glyphs));
            if (whole != null) { out.add(whole); return; }
        }
        // A byte with no token comes back as -1 less its offset in the word.
        for (int symbol : merge(bytes)) {
            if (symbol >= 0) { out.add(symbol); continue; }
            if (skipMissing) continue;
            int at = -1 - symbol;
            int cp = first, seen = 0;
            while (seen + utf8Length(cps[cp]) <= at) seen += utf8Length(cps[cp++]);
            throw new InvalidArgument(UNREPRESENTABLE_INPUT, UTF16_INDEX, charAt[cp], "The vocabulary has no token for byte 0x"
                    + Integer.toHexString(bytes[at] & 255));
        }
    }

    /** llama.cpp's merge loop over the bytes of one word: by rank, then leftmost. A byte without a token stays -1. */
    private int[] merge(byte[] bytes) {
        int n = bytes.length;
        int[] symbol = new int[n], previous = new int[n], next = new int[n];
        for (int i = 0; i < n; i++) {
            symbol[i] = byteIds[bytes[i] & 255];
            previous[i] = i - 1;
            next[i] = i == n - 1 ? -1 : i + 1;
        }
        var queue = new PriorityQueue<long[]>((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
        for (int i = 0; i < n - 1; i++) offer(i, i + 1, symbol, queue);
        while (!queue.isEmpty()) {
            long[] m = queue.poll();
            int l = (int) m[1], r = (int) m[2];
            if (next[l] != r || symbol[l] != (int) m[3] || symbol[r] != (int) m[4]) continue;
            symbol[l] = merged[(int) m[0]];
            symbol[r] = -2;
            next[l] = next[r];
            if (next[l] >= 0) previous[next[l]] = l;
            offer(previous[l], l, symbol, queue);
            offer(l, next[l], symbol, queue);
        }
        var result = new IntList(n);
        for (int i = 0; i >= 0 && n > 0; i = next[i]) result.add(symbol[i] >= 0 ? symbol[i] : -1 - i);
        return result.toArray();
    }

    private static int utf8Length(int cp) { return cp < 0x80 ? 1 : cp < 0x800 ? 2 : cp < 0x10000 ? 3 : 4; }

    private void offer(int left, int right, int[] symbol, PriorityQueue<long[]> queue) {
        if (left < 0 || right < 0 || symbol[left] < 0 || symbol[right] < 0) return;
        Integer rank = ranks.get(pair(symbol[left], symbol[right]));
        if (rank != null) queue.add(new long[] {rank, left, right, symbol[left], symbol[right]});
    }

    private static long pair(int left, int right) { return (long) left << 32 | Integer.toUnsignedLong(right); }

    private static final class IntList {
        int[] items;
        int size;
        IntList() {} // No backing array for counting.
        IntList(int capacity) { items = new int[Math.max(capacity, 16)]; }
        void add(int value) {
            if (items == null) { size++; return; }
            if (size == items.length) items = Arrays.copyOf(items, size * 2);
            items[size++] = value;
        }
        int[] toArray() { return Arrays.copyOf(items, size); }
    }
}
