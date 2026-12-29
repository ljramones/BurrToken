package org.dynamisengine.burrtoken;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import static org.dynamisengine.burrtoken.TokenizerFailure.Code.*;

/** Read-only vocabulary trie shared by greedy WordPiece and maximum-score Unigram segmentation. */
final class SubwordSegmenter {
    private static final class Node {
        Map<Character, Node> children;
        int id = -1;

        Node add(char c) {
            if (children == null) children = new HashMap<>(2);
            return children.computeIfAbsent(c, ignored -> new Node());
        }

        Node get(char c) { return children == null ? null : children.get(c); }
    }

    private final Node root = new Node();
    private final float[] scores;
    private final int unknown;
    private final boolean json;
    private final double penalty;

    SubwordSegmenter(String[] tokens, int[] types, float[] scores, int unknown, boolean json) {
        this.json = json;
        this.scores = scores;
        this.unknown = unknown;
        double minimum = Double.POSITIVE_INFINITY;
        int count = 0;
        for (int i = 0; i < tokens.length; i++) {
            if (types[i] == 6 || (types[i] == 2 && i != unknown))
                throw new InvalidArgument(UNSUPPORTED_RULE, "Unexpected byte or unknown token");
            if (types[i] != 1) continue;
            String piece = tokens[i];
            Node node = root;
            for (int j = 0; j < piece.length(); j++) node = node.add(piece.charAt(j));
            node.id = i;
            count++;
            if (scores != null) minimum = Math.min(minimum, scores[i]);
        }
        if (count == 0 || root.get('▁') == null)
            throw new InvalidArgument(INVALID_DEFINITION, "Expected GGUF word-start pieces");
        penalty = minimum - 10;
    }

    void encode(String text, SentencePieceEncoder.Output out) {
        if (scores == null) wordPiece(text, out);
        else if (json) {
            // Metaspace with prepend_scheme=always and split=true. Preserve every space.
            String marked = text.replace(' ', '▁');
            if (!marked.isEmpty() && marked.charAt(0) != '▁') marked = "▁" + marked;
            for (int start = 0; start < marked.length();) {
                int next = marked.indexOf('▁', start + 1);
                if (next < 0) next = marked.length();
                segment(marked.substring(start, next), out);
                start = next;
            }
        } else unigram(text, out);
    }

    private void unigram(String text, SentencePieceEncoder.Output out) {
        var normalized = new StringBuilder();
        boolean space = true;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == ' ') {
                space = true;
            } else {
                if (space) normalized.append('▁');
                normalized.append(c);
                space = false;
            }
        }
        segment(normalized, out);
    }

    private void segment(CharSequence normalized, SentencePieceEncoder.Output out) {
        int n = normalized.length();
        if (n == 0) return;
        double[] best = new double[n + 1];
        Arrays.fill(best, Double.NEGATIVE_INFINITY);
        best[0] = 0;
        int[] previous = new int[n + 1], piece = new int[n + 1];
        for (int start = 0; start < n;) {
            int next = start + Character.charCount(Character.codePointAt(normalized, start));
            boolean single = false;
            Node node = root;
            for (int end = start; end < n;) {
                node = node.get(normalized.charAt(end++));
                if (node == null) break;
                if (node.id < 0) continue;
                if (end == next) single = true;
                double score = best[start] + scores[node.id];
                // Strict comparison keeps the earliest predecessor on ties.
                if (score > best[end]) {
                    best[end] = score;
                    previous[end] = start;
                    piece[end] = node.id;
                }
            }
            if (!single && best[start] + penalty > best[next]) {
                best[next] = best[start] + penalty;
                previous[next] = start;
                piece[next] = unknown;
            }
            start = next;
        }
        // Reuse the score path's ID array while walking backwards. Adjacent unknowns coalesce.
        int from = n + 1;
        for (int at = n; at > 0; at = previous[at]) {
            int id = piece[at];
            if (id != unknown || from > n || piece[from] != unknown) piece[--from] = id;
        }
        while (from <= n) out.add(piece[from++]);
    }

    private void wordPiece(String text, SentencePieceEncoder.Output out) {
        if (json) {
            jsonWordPiece(text, out);
            return;
        }
        // GGUF: llama.cpp's order, where U+000B, U+000C and U+0085 separate words.
        var word = new StringBuilder();
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (cp >= 128) {
                String scalar = Character.toString(cp);
                cp = Normalizer.normalize(scalar, Normalizer.Form.NFD).codePointAt(0);
            }
            int type = Character.getType(cp);
            int category = cp < 128 ? CharacterTable.OTHER : CharacterTable.of(cp);
            boolean removed = cp == 0xfffd || type == Character.PRIVATE_USE || type == Character.CONTROL
                    || type == Character.FORMAT || category == CharacterTable.MARK;
            if (cp == 32 || category == CharacterTable.SPACE || (cp >= 9 && cp <= 13)) {
                emitWord(word, out);
            } else if (removed) {
                continue;
            } else if (punctuation(cp, category) || ideograph(cp)) {
                emitWord(word, out);
                word.appendCodePoint(cp);
                emitWord(word, out);
            } else {
                word.appendCodePoint(Character.toLowerCase(cp));
            }
        }
        emitWord(word, out);
    }

    /**
     * tokenizer.json (burr.hf-wordpiece.v3): BertNormalizer, then BertPreTokenizer's whitespace split and punctuation
     * isolation, in the reference's order and with its Unicode data.
     */
    private void jsonWordPiece(String text, SentencePieceEncoder.Output out) {
        var word = new StringBuilder();
        for (int cp : BertNormalizer.normalize(text)) {
            int kind = BertNormalizer.kind(cp);
            if (kind == BertTables.SPACE) {
                emitWord(word, out);
            } else if (kind == BertTables.PUNCTUATION) {
                emitWord(word, out);
                word.appendCodePoint(cp);
                emitWord(word, out);
            } else {
                word.appendCodePoint(cp);
            }
        }
        emitWord(word, out);
    }

    private static boolean punctuation(int cp, int category) {
        return cp < 128 ? cp >= 33 && cp <= 126 && !Character.isLetterOrDigit(cp)
                : category == CharacterTable.PUNCTUATION;
    }

    // Match b13368's Extension E lower bound, including its gap after U+2B81F.
    private static boolean ideograph(int cp) {
        return cp >= 0x4e00 && cp <= 0x9fff || cp >= 0x3400 && cp <= 0x4dbf ||
                cp >= 0x20000 && cp <= 0x2a6df || cp >= 0x2a700 && cp <= 0x2b73f ||
                cp >= 0x2b740 && cp <= 0x2b81f || cp >= 0x2b920 && cp <= 0x2ceaf ||
                cp >= 0xf900 && cp <= 0xfaff || cp >= 0x2f800 && cp <= 0x2fa1f;
    }

    private void emitWord(StringBuilder word, SentencePieceEncoder.Output out) {
        if (json && word.codePointCount(0, word.length()) > 100) {
            out.add(unknown);
            word.setLength(0);
            return;
        }
        int mark = out.size;
        for (int start = 0; start < word.length();) {
            Node node = start == 0 ? root.get('▁') : root;
            // tokenizer.json: word-start pieces are stored behind U+2581, which no JSON token contains, so a
            // continuation never begins with it.
            if (json && start > 0 && word.charAt(start) == '▁') node = null;
            int id = -1, end = start;
            for (int j = start; node != null && j < word.length(); j++) {
                node = node.get(word.charAt(j));
                if (node == null) break;
                if (node.id >= 0) {
                    id = node.id;
                    end = j + 1;
                }
            }
            if (id < 0) {
                out.size = mark;
                out.add(unknown);
                break;
            }
            out.add(id);
            start = end;
        }
        word.setLength(0);
    }
}
