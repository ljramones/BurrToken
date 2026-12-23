package org.dynamisengine.burrtoken;

import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.dynamisengine.burrtoken.TokenizerFailure.Code.*;

/** Opt-in scored BPE. All mutable merge state belongs to one call. */
final class SentencePieceEncoder {
    private static final int NORMAL = 1, UNKNOWN = 2, CONTROL = 3, USER = 4, UNUSED = 5, BYTE = 6;
    private final String[] tokens;
    private final int[] types;
    private final float[] scores;
    private final int[] fallback = new int[256];
    private final Map<String, Integer> ids;
    private final Map<Character, List<Integer>> specials = new HashMap<>();
    private final BitSet stops = new BitSet();
    private final int bos;
    private final boolean prefix;
    private final int longest;
    private final int[] specialLengths;

    SentencePieceEncoder(TokenizerDefinition definition, String[] tokens, int[] types) {
        this.tokens = tokens;
        this.types = types;
        scores = definition.scores();
        specialLengths = new int[tokens.length];
        bos = definition.bos();
        prefix = definition.addSpacePrefix();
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
        for (int id : fallback)
            if (id < 0) throw new InvalidArgument(INVALID_DEFINITION, "Incomplete byte fallback");
        if (!ids.containsKey("▁") || types[ids.get("▁")] != NORMAL)
            throw new InvalidArgument(INVALID_DEFINITION, "Missing SentencePiece space marker");
        longest = max;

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

    private static final class Output {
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
        Integer id = ids.get(text.substring(left, end));
        if (id != null && types[id] == NORMAL) queue.add(new Pair(left, right, end, scores[id]));
    }

    private void ordinary(String source, int start, int end, Output out) {
        if (start == end) return;
        String text = (prefix ? "▁" : "") + source.substring(start, end).replace(' ', '▁');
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
