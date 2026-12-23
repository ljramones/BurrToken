package org.dynamisengine.burrtoken;

import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.dynamisengine.burrtoken.TokenizerFailure.Code.*;

/** Shared special-token handling for space-marked vocabularies. Segmentation state is per call. */
final class SentencePieceEncoder {
    private static final int NORMAL = 1, UNKNOWN = 2, CONTROL = 3, USER = 4, UNUSED = 5, BYTE = 6;
    private final String[] tokens;
    private final int[] types;
    private final float[] scores;
    private record Merge(String left, String right) {}
    private final Map<Merge, Integer> ranks;
    private final int[] fallback = new int[256];
    private final Map<String, Integer> ids;
    private final Map<Character, List<Integer>> specials = new HashMap<>();
    private final BitSet stops = new BitSet();
    private final BitSet stripRight = new BitSet();
    private final int bos;
    private final boolean prefix;
    private final boolean splitNewlines;
    private final SubwordSegmenter segmenter;
    private final int longest;
    private final int[] specialLengths;

    SentencePieceEncoder(TokenizerDefinition definition, String[] tokens, int[] types) {
        this.tokens = tokens;
        this.types = types;
        scores = definition.gemma4() || definition.wordPiece() ? null : definition.scores();
        specialLengths = new int[tokens.length];
        bos = definition.bos();
        prefix = definition.addSpacePrefix();
        splitNewlines = definition.gemma4() && !definition.jsonSubword();
        stops.set(definition.eos());
        for (int id : definition.stops()) stops.set(id);
        ids = HashMap.newHashMap(tokens.length);
        Arrays.fill(fallback, -1);
        int max = 0;
        for (int i = 0; i < tokens.length; i++) {
            String piece = tokens[i];
            if (ids.put(piece, i) != null) throw invalid(i, "Duplicate piece");
            if (stops.get(i) || i == bos) {
                if (types[i] != CONTROL && types[i] != USER) throw invalid(i, "Expected a control or user piece");
                types[i] = CONTROL;
            }
            switch (types[i]) {
                case BYTE -> {
                    if (!piece.matches("<0x[0-9A-F]{2}>")) throw invalid(i, "Invalid fallback byte");
                    fallback[Integer.parseInt(piece, 3, 5, 16)] = i;
                }
                case NORMAL -> max = Math.max(max, piece.length());
                case USER, UNKNOWN, CONTROL -> {
                    specialLengths[i] = piece.getBytes(UTF_8).length;
                    specials.computeIfAbsent(piece.charAt(0), key -> new ArrayList<>()).add(i);
                }
                case UNUSED -> { }
                default -> throw invalid(i, "Unsupported SentencePiece type");
            }
        }
        if (definition.unknown() >= 0) {
            segmenter = new SubwordSegmenter(tokens, types, scores, definition.unknown(), definition.jsonSubword());
            longest = max;
            ranks = null;
            return;
        }
        segmenter = null;
        for (int id : fallback)
            if (id < 0) throw new InvalidArgument(INVALID_DEFINITION, "Incomplete byte fallback");
        if (!ids.containsKey("▁") || types[ids.get("▁")] != NORMAL)
            throw new InvalidArgument(INVALID_DEFINITION, "Missing SentencePiece space marker");
        if (definition.phi3()) {
            for (var group : specials.values())
                for (int id : group) stripRight.set(id);
            for (String name : List.of("<unk>", "<s>", "<|endoftext|>")) {
                Integer id = ids.get(name);
                if (id == null || !stripRight.get(id))
                    throw new InvalidArgument(INVALID_DEFINITION, "Missing Phi-3 special token");
                stripRight.clear(id);
            }
        }
        longest = max;
        ranks = definition.gemma4() ? prepareRanks(definition.merges()) : null;
    }

    private Map<Merge, Integer> prepareRanks(String[] merges) {
        var result = HashMap.<Merge, Integer>newHashMap(merges.length);
        for (int i = 0; i < merges.length; i++) {
            String rule = merges[i];
            int space = rule.indexOf(' ');
            if (space <= 0 || space == rule.length() - 1 || rule.indexOf(' ', space + 1) >= 0)
                throw badMerge(i);
            String left = rule.substring(0, space), right = rule.substring(space + 1);
            if (!ids.containsKey(left) || !ids.containsKey(right) || !ids.containsKey(left + right)
                    || result.putIfAbsent(new Merge(left, right), i) != null) throw badMerge(i);
        }
        return result;
    }

    private static InvalidArgument badMerge(int rank) {
        return new InvalidArgument(INVALID_DEFINITION, TokenizerFailure.Unit.MERGE_RANK, rank,
                "Malformed, unresolved or duplicate Gemma 4 merge");
    }

    private static InvalidArgument invalid(int id, String message) {
        return new InvalidArgument(INVALID_DEFINITION, TokenizerFailure.Unit.TOKEN_INDEX, id, message);
    }

    boolean addsPrefix() { return prefix; }
    boolean isStop(int id) { return stops.get(id); }

    byte[] tokenBytes(int id, boolean render) {
        String piece = tokens[id];
        return switch (types[id]) {
            case NORMAL -> piece.replace('▁', ' ').getBytes(UTF_8);
            case BYTE -> new byte[]{(byte) Integer.parseInt(piece, 3, 5, 16)};
            case USER -> piece.getBytes(UTF_8);
            case UNKNOWN, CONTROL -> render ? piece.getBytes(UTF_8) : new byte[0];
            default -> new byte[0];
        };
    }

    static final class Output {
        int[] ids;
        int size;
        Output(boolean countOnly) { if (!countOnly) ids = new int[32]; }
        void add(int id) {
            if (ids != null) {
                if (ids.length == size) ids = Arrays.copyOf(ids, Math.multiplyExact(size, 2));
                ids[size] = id;
            }
            size = Math.incrementExact(size);
        }
    }

    int[] encode(String text, EncodeOptions options) {
        var out = process(text, options, false);
        return Arrays.copyOf(out.ids, out.size);
    }

    int count(String text, EncodeOptions options) { return process(text, options, true).size; }

    private Output process(String text, EncodeOptions options, boolean countOnly) {
        var out = new Output(countOnly);
        if (options.addBos()) {
            if (bos < 0) throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Missing BOS");
            out.add(bos);
        }
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            if (cp >= 0xd800 && cp <= 0xdfff)
                throw new InvalidArgument(MALFORMED_INPUT, TokenizerFailure.Unit.UTF16_INDEX, i, "Unpaired surrogate");
            i += Character.charCount(cp);
        }
        // Special spellings compete globally by byte length, then vocabulary order.
        // A longer match may start inside a shorter one that starts earlier.
        var candidates = new ArrayList<Integer>();
        var seen = new BitSet();
        for (int i = 0; i < text.length(); i++) {
            char first = text.charAt(i);
            var list = specials.get(first);
            if (list == null || seen.get(first)) continue;
            seen.set(first);
            for (int id : list)
                if (options.parseSpecial() || types[id] == USER) candidates.add(id);
        }
        candidates.sort(Comparator.comparingInt((Integer id) -> specialLengths[id]).reversed()
                .thenComparingInt(Integer::intValue));
        var accepted = new TreeMap<Integer, Integer>();
        for (int id : candidates) {
            String piece = tokens[id];
            int at = 0;
            while ((at = text.indexOf(piece, at)) >= 0) {
                var previous = accepted.lowerEntry(at + piece.length());
                if (previous != null && previous.getKey() + tokens[previous.getValue()].length() > at) {
                    at = previous.getKey() + tokens[previous.getValue()].length();
                } else {
                    accepted.put(at, id);
                    at += piece.length();
                }
            }
        }
        int start = 0;
        for (var entry : accepted.entrySet()) {
            ordinary(text, start, entry.getKey(), out);
            int id = entry.getValue();
            out.add(id);
            start = entry.getKey() + tokens[id].length();
            if (stripRight.get(id)) {
                Integer following = accepted.higherKey(entry.getKey());
                int limit = following == null ? text.length() : following;
                while (start < limit && " \t\r\n\f\u000b".indexOf(text.charAt(start)) >= 0) start++;
            }
        }
        ordinary(text, start, text.length(), out);
        return out;
    }

    private record Pair(int left, int right, int end, float score) implements Comparable<Pair> {
        @Override public int compareTo(Pair other) {
            return score == other.score ? Integer.compare(left, other.left) : Float.compare(other.score, score);
        }
    }

    private void offer(String text, int left, int[] next, PriorityQueue<Pair> queue) {
        if (left < 0 || next[left] == text.length()) return;
        int right = next[left], end = next[right];
        if (end - left > longest) return;
        if (ranks != null) {
            Integer rank = ranks.get(new Merge(text.substring(left, right), text.substring(right, end)));
            // The bounded table fits exactly within a float's integer precision.
            if (rank != null) queue.add(new Pair(left, right, end, -rank));
            return;
        }
        Integer id = ids.get(text.substring(left, end));
        if (id != null && types[id] == NORMAL) queue.add(new Pair(left, right, end, scores[id]));
    }

    private void ordinary(String source, int start, int end, Output out) {
        if (start == end) return;
        if (segmenter != null) {
            segmenter.encode(source.substring(start, end), out);
            return;
        }
        String text = (prefix ? "▁" : "") + source.substring(start, end).replace(' ', '▁');
        if (!splitNewlines) {
            merge(text, out);
            return;
        }
        // Gemma 4 splits runs of LF before applying raw-text BPE.
        for (int from = 0; from < text.length();) {
            boolean newline = text.charAt(from) == '\n';
            int to = from + 1;
            while (to < text.length() && (text.charAt(to) == '\n') == newline) to++;
            String run = text.substring(from, to);
            Integer exact = newline ? ids.get(run) : null;
            if (exact != null && types[exact] == NORMAL) out.add(exact);
            else merge(run, out);
            from = to;
        }
    }

    private void merge(String text, Output out) {
        int[] previous = new int[text.length()], next = new int[text.length()];
        var queue = new PriorityQueue<Pair>();
        int last = -1;
        for (int at = 0; at < text.length(); at = next[at]) {
            previous[at] = last;
            next[at] = at + Character.charCount(text.codePointAt(at));
            offer(text, last, next, queue);
            last = at;
        }
        while (!queue.isEmpty()) {
            var pair = queue.remove();
            int left = pair.left, right = pair.right;
            if (next[left] != right || next[right] != pair.end) continue;
            next[left] = pair.end;
            next[right] = -1;
            if (pair.end < text.length()) previous[pair.end] = left;
            offer(text, previous[left], next, queue);
            offer(text, left, next, queue);
        }
        for (int at = 0; at < text.length(); at = next[at]) {
            String piece = text.substring(at, next[at]);
            Integer id = ids.get(piece);
            if (id != null && types[id] == NORMAL) out.add(id);
            else for (byte b : piece.getBytes(UTF_8)) out.add(fallback[b & 255]);
        }
    }
}
