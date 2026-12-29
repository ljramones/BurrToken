package org.dynamisengine.burrtoken;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * BertNormalizer and BertPreTokenizer parity for tokenizer.json WordPiece (BG2 WP3, burr.hf-wordpiece.v3). Every
 * expected value comes from tokenizers 0.23.3: its MiniLM-configured normalizer for the normalized strings, and the
 * fixture below with add_special_tokens=False, no truncation and no padding for the IDs. Cases cover Hangul (H1),
 * spacing and enclosing marks (H2), multi-scalar decompositions (H3), the reference's Unicode tables (H4) and the
 * word-start marker (X1).
 */
class WordPieceUnicodeTest {
    @TempDir Path dir;
    private static final EncodeOptions PARSED = new EncodeOptions(false, true);
    private static final EncodeOptions LITERAL = new EncodeOptions(false, false);

    private static String special(int id, String content) {
        return """
                {"id":%d,"content":"%s","single_word":false,"lstrip":false,"rstrip":false,"normalized":false,"special":true}\
                """.formatted(id, content);
    }

    private static final String SINGLE = """
            [{"SpecialToken":{"id":"[CLS]","type_id":0}},{"Sequence":{"id":"A","type_id":0}},\
            {"SpecialToken":{"id":"[SEP]","type_id":0}}]""";
    private static final String PAIR = """
            [{"SpecialToken":{"id":"[CLS]","type_id":0}},{"Sequence":{"id":"A","type_id":0}},\
            {"SpecialToken":{"id":"[SEP]","type_id":0}},{"Sequence":{"id":"B","type_id":1}},\
            {"SpecialToken":{"id":"[SEP]","type_id":1}}]""";

    private static String fixture(String postProcessor) {
        return """
                {"version":"1.0","truncation":null,"padding":null,"added_tokens":[%s,%s,%s,%s,%s],
                 "normalizer":{"type":"BertNormalizer","clean_text":true,"handle_chinese_chars":true,"strip_accents":null,
                  "lowercase":true},
                 "pre_tokenizer":{"type":"BertPreTokenizer"},
                 "post_processor":%s,
                 "decoder":{"type":"WordPiece","prefix":"##","cleanup":true},
                 "model":{"type":"WordPiece","unk_token":"[UNK]","continuing_subword_prefix":"##",
                  "max_input_chars_per_word":100,"vocab":{"[PAD]":0,"[UNK]":1,"[CLS]":2,"[SEP]":3,"[MASK]":4,
                  "ab":5,"cd":6,"##cd":7,",":8,"\u4e2d":9,"a":10,"##b":11,"\u1100":12,"##\u1161":13,"##\u11a8":14,
                  "\u0915":15,"##\u093f":16,"\u0b92":17,"##\u0bbe":18,"##\u2e52":19,"\u166d":20,"[":21,"]":22,"cls":23,
                  "sep":24,"pad":25,"mask":26,"unk":27,"\u8c48":28,"i":29,"##\u20dd":30}}}
                """.formatted(special(0, "[PAD]"), special(1, "[UNK]"), special(2, "[CLS]"), special(3, "[SEP]"),
                special(4, "[MASK]"), postProcessor);
    }

    private static String template(String single, String pair) {
        return """
                {"type":"TemplateProcessing","single":%s,"pair":%s,
                 "special_tokens":{"[CLS]":{"id":"[CLS]","ids":[2],"tokens":["[CLS]"]},
                  "[SEP]":{"id":"[SEP]","ids":[3],"tokens":["[SEP]"]}}}""".formatted(single, pair);
    }

    private Tokenizer load(String postProcessor) throws IOException {
        return Tokenizer.loadExperimental(Files.writeString(dir.resolve("tokenizer.json"), fixture(postProcessor),
                StandardCharsets.UTF_8));
    }

    private static String text(int[] scalars) {
        var out = new StringBuilder();
        for (int cp : scalars) out.appendCodePoint(cp);
        return out.toString();
    }

    @Test void normalizationMatchesTheReferenceInEveryLocale() {
        Map<String, String> normalized = new LinkedHashMap<>();
        normalized.put("\ud55c\uad6d\uc5b4", "\u1112\u1161\u11ab\u1100\u116e\u11a8\u110b\u1165");
        normalized.put("\uac01", "\u1100\u1161\u11a8");
        normalized.put("ab\uac00cd", "ab\u1100\u1161cd");
        normalized.put("\u1100\u1161", "\u1100\u1161");
        normalized.put("\u3131\u314f", "\u3131\u314f");
        normalized.put("\uffa1\uffc2", "\uffa1\uffc2");
        normalized.put("\u0915\u093f", "\u0915\u093f");
        normalized.put("a\u093f", "a\u093f");
        normalized.put("\u0928\u093f\u0930\u094d", "\u0928\u093f\u0930");
        normalized.put("ab\u20ddcd", "ab\u20ddcd");
        normalized.put("a\u0488", "a\u0488");
        normalized.put("\u0bca", "\u0bc6\u0bbe");
        normalized.put("\u0bcb\u0bcc", "\u0bc7\u0bbe\u0bc6\u0bd7");
        normalized.put("\u0dda\u0ddd", "\u0dd9\u0dd9\u0dcf");
        normalized.put("ab\u2e52cd", "ab\u2e52cd");
        normalized.put("\u2e52", "\u2e52");
        normalized.put("ab\u166dcd", "ab\u166dcd");
        normalized.put("ab\ud804\uddc9cd", "ab\ud804\uddc9cd");
        normalized.put("ab\u2e4fcd", "ab\u2e4fcd");
        normalized.put("\u0130stanbul", "istanbul");
        normalized.put("I\u0131i", "i\u0131i");
        normalized.put("\u01c5", "\u01c6");
        normalized.put("\u1e9e", "\u00df");
        normalized.put("\ua7ce\ua7d2\ua7d4", "\ua7cf\ua7d3\ua7d5");
        normalized.put("\ud81b\udea0", "\ud81b\udebb");
        normalized.put("\ud806\udd38", "\ud806\udd38");
        normalized.put("\ud806\udd35\ud806\udd30", "\ud806\udd35\ud806\udd30");
        normalized.put("a\ud83a\udd44b", "a\ud83a\udd44b");
        normalized.put("a\u1dfbb", "a\u1dfbb");
        normalized.put("a\ud804\udccdb", "a\ud804\udccdb");
        normalized.put("a\ud80d\udc30b", "a\ud80d\udc30b");
        normalized.put("a\u180eb", "ab");
        normalized.put("a\u061cb", "ab");
        normalized.put("a\u2066b", "ab");
        normalized.put("a\u200bb", "ab");
        normalized.put("a\ud834\udd6d\ud834\udd65b", "a\ud834\udd65\ud834\udd6db");
        normalized.put("a\ud834\udd6d\ud834\udd65\ud834\udd6d\ud834\udd65\ud834\udd6d\ud834\udd65\ud834\udd6d\ud834\udd65\ud834\udd6d\ud834\udd65\ud834\udd6d\ud834\udd65\ud834\udd6d\ud834\udd65\ud834\udd6d\ud834\udd65\ud834\udd6d\ud834\udd65\ud834\udd6d\ud834\udd65\ud834\udd6d\ud834\udd65\ud834\udd6d\ud834\udd65\ud834\udd6d\ud834\udd65\ud834\udd6d\ud834\udd65\ud834\udd6d\ud834\udd65\ud834\udd6d\ud834\udd65\ud834\udd6d\ud834\udd65\ud834\udd6d\ud834\udd65\ud834\udd6d\ud834\udd65\ud834\udd6d\ud834\udd65b", "a\ud834\udd65\ud834\udd65\ud834\udd65\ud834\udd65\ud834\udd65\ud834\udd65\ud834\udd65\ud834\udd65\ud834\udd65\ud834\udd65\ud834\udd65\ud834\udd65\ud834\udd65\ud834\udd65\ud834\udd65\ud834\udd65\ud834\udd65\ud834\udd65\ud834\udd65\ud834\udd65\ud834\udd6d\ud834\udd6d\ud834\udd6d\ud834\udd6d\ud834\udd6d\ud834\udd6d\ud834\udd6d\ud834\udd6d\ud834\udd6d\ud834\udd6d\ud834\udd6d\ud834\udd6d\ud834\udd6d\ud834\udd6d\ud834\udd6d\ud834\udd6d\ud834\udd6d\ud834\udd6d\ud834\udd6d\ud834\udd6db");
        normalized.put("a\u0301\ud834\udd6d\u0316\ud834\udd65b", "a\ud834\udd65\ud834\udd6db");
        normalized.put("\uf900\ud87e\udc00", " \u8c48  \u4e3d ");
        normalized.put("ab\ud86d\udf40cd", "ab \ud86d\udf40 cd");
        normalized.put("ab\u3000cd\u00a0ef\u2028gh", "ab cd ef gh");
        normalized.put("ab\u000bcd\u0085", "abcd");
        normalized.put("a\u25811b", "a\u25811b");
        normalized.put("ab\u2581cd", "ab\u2581cd");
        normalized.put("\u2581", "\u2581");
        normalized.put("\u00c5\u212b\u2126", "aa\u03c9");
        normalized.put("\u1e9b\u0323", "\u017f");
        normalized.put("\u0344\u0f73\u0f75", "");
        normalized.put("\u1fed\u1fee", "\u00a8\u00a8");
        normalized.put("\ud834\udd5e\ud834\udd60", "\ud834\udd57\ud834\udd65\ud834\udd58\ud834\udd65\ud834\udd6e");
        normalized.put("\u0958\u09dc", "\u0915\u09a1");
        normalized.put("\ufb1d\ufb2a", "\u05d9\u05e9");
        Locale saved = Locale.getDefault();
        try {
            for (var locale : List.of(Locale.ROOT, Locale.forLanguageTag("tr-TR"), Locale.forLanguageTag("lt-LT"))) {
                Locale.setDefault(locale);
                for (var entry : normalized.entrySet())
                    assertEquals(entry.getValue(), text(BertNormalizer.normalize(entry.getKey())), entry.getKey() + " " + locale);
            }
        } finally {
            Locale.setDefault(saved);
        }
    }

    @Test void idsMatchTheReferenceWithAndWithoutSpecialParsing() throws IOException {
        // Each value: {encode_special_tokens=False, encode_special_tokens=True}, as PARSED and LITERAL.
        Map<String, int[][]> ids = new LinkedHashMap<>();
        ids.put("ab\u2581cd", new int[][]{{1}, {1}});
        ids.put("\u2581ab", new int[][]{{1}, {1}});
        ids.put("ab\u2581", new int[][]{{1}, {1}});
        ids.put("ab \u2581 cd", new int[][]{{5, 1, 6}, {5, 1, 6}});
        ids.put("ab\u2e52cd", new int[][]{{5, 19, 7}, {5, 19, 7}});
        ids.put("ab\u2e52", new int[][]{{5, 19}, {5, 19}});
        ids.put("\ud55c", new int[][]{{1}, {1}});
        ids.put("\uac01", new int[][]{{12, 13, 14}, {12, 13, 14}});
        ids.put("\u0915\u093f", new int[][]{{15, 16}, {15, 16}});
        ids.put("\u0b92\u0bbe", new int[][]{{17, 18}, {17, 18}});
        ids.put("\u0bca", new int[][]{{1}, {1}});
        ids.put("ab\u166dcd", new int[][]{{5, 20, 6}, {5, 20, 6}});
        ids.put("\uf900", new int[][]{{28}, {28}});
        ids.put("\u0130", new int[][]{{29}, {29}});
        ids.put("ab\u20ddcd", new int[][]{{5, 30, 7}, {5, 30, 7}});
        ids.put("a\u20dd", new int[][]{{10, 30}, {10, 30}});
        ids.put("[cls]", new int[][]{{21, 23, 22}, {21, 23, 22}});
        ids.put("[CLS]", new int[][]{{2}, {21, 23, 22}});
        ids.put("[SEP]", new int[][]{{3}, {21, 24, 22}});
        ids.put("[PAD]", new int[][]{{0}, {21, 25, 22}});
        ids.put("[MASK]", new int[][]{{4}, {21, 26, 22}});
        ids.put("[UNK]", new int[][]{{1}, {21, 27, 22}});
        ids.put("ab[MASK]cd", new int[][]{{5, 4, 6}, {5, 21, 26, 22, 6}});
        ids.put("ab [PAD] cd", new int[][]{{5, 0, 6}, {5, 21, 25, 22, 6}});
        ids.put("[CLS][SEP]", new int[][]{{2, 3}, {21, 23, 22, 21, 24, 22}});
        ids.put("[[SEP]]", new int[][]{{21, 3, 22}, {21, 21, 24, 22, 22}});
        ids.put("[SEP", new int[][]{{21, 24}, {21, 24}});
        ids.put("SEP]", new int[][]{{24, 22}, {24, 22}});
        ids.put("[ CLS ]", new int[][]{{21, 23, 22}, {21, 23, 22}});
        ids.put("[Mask]", new int[][]{{21, 26, 22}, {21, 26, 22}});
        ids.put("[UNK]ab", new int[][]{{1, 5}, {21, 27, 22, 5}});
        ids.put("ab[UNK]", new int[][]{{5, 1}, {5, 21, 27, 22}});
        ids.put("[PAD][PAD]", new int[][]{{0, 0}, {21, 25, 22, 21, 25, 22}});
        ids.put("\uff3bCLS\uff3d", new int[][]{{1, 23, 1}, {1, 23, 1}});
        ids.put("[CLS]\u0301", new int[][]{{2}, {21, 23, 22}});
        ids.put("\u0301[SEP]", new int[][]{{3}, {21, 24, 22}});
        ids.put("a[MASK]b[UNK]c[PAD]d[SEP]e[CLS]", new int[][]{{10, 4, 1, 1, 1, 0, 1, 3, 1, 2}, {10, 21, 26, 22, 1, 21, 27, 22, 1, 21, 25, 22, 1, 21, 24, 22, 1, 21, 23, 22}});
        var t = load(template(SINGLE, PAIR));
        assertTrue(t.definitionId().startsWith("burr.hf-wordpiece.v3:"));
        for (var entry : ids.entrySet()) {
            String input = entry.getKey();
            assertArrayEquals(entry.getValue()[0], t.encode(input, PARSED), input);
            assertArrayEquals(entry.getValue()[1], t.encode(input, LITERAL), input);
            assertEquals(entry.getValue()[0].length, t.count(input, PARSED), input);
            assertEquals(entry.getValue()[1].length, t.count(input, LITERAL), input);
            int[] raw = t.encode(input, EncodeOptions.RAW);
            assertEquals(2, raw[0], input);
            assertArrayEquals(entry.getValue()[1], Arrays.copyOfRange(raw, 1, raw.length), input);
        }
    }

    @Test void aContinuationNeverStartsWithTheWordStartMarker() throws IOException {
        // The vocabulary keeps word-start pieces behind U+2581. Before BG2, "ab\u2581cd" reached "cd" (ID 6) as a
        // continuation and gave [5, 6]. The reference has no piece that can cover U+2581, so the word is unknown.
        var t = load(template(SINGLE, PAIR));
        for (String input : List.of("ab\u2581cd", "\u2581ab", "ab\u2581", "a\u2581\u2581b", "ab\u2581\u2581cd"))
            assertArrayEquals(new int[]{1}, t.encode(input, PARSED), input);
        assertArrayEquals(new int[]{5, 1, 6}, t.encode("ab \u2581 cd", PARSED));
    }

    @Test void theBertPairTemplateIsRequired() throws IOException {
        // Accepted: the BERT pair template, no pair template, and BertProcessing.
        for (String post : List.of(template(SINGLE, PAIR), template(SINGLE, "null"),
                "{\"type\":\"BertProcessing\",\"cls\":[\"[CLS]\",2],\"sep\":[\"[SEP]\",3]}")) {
            assertArrayEquals(new int[]{5, 6}, load(post).encode("ab cd", PARSED), post);
        }
        // Refused: any other pair template, naming the key path.
        String noFinalSep = PAIR.substring(0, PAIR.lastIndexOf(",{\"SpecialToken\"")) + "]";
        String sepFirst = PAIR.replaceFirst("\\[CLS\\]", "[SEP]");
        String swapped = PAIR.replace("\"id\":\"A\"", "\"id\":\"X\"").replace("\"id\":\"B\"", "\"id\":\"A\"")
                .replace("\"id\":\"X\"", "\"id\":\"B\"");
        String typeIds = PAIR.replace("\"id\":\"B\",\"type_id\":1", "\"id\":\"B\",\"type_id\":0");
        for (String pair : List.of(noFinalSep, sepFirst, swapped, typeIds, SINGLE, "[]")) {
            var failure = assertThrows(IOException.class, () -> load(template(SINGLE, pair)), pair);
            assertTrue(failure.getMessage().contains("post_processor.pair"), failure.getMessage());
        }
    }

    @Test void longRunsOfMarksAreOrderedWithoutQuadraticWork() {
        // U+1D16D (class 226) and U+1D165 (class 216) are spacing marks: neither is deleted, so their order shows.
        int n = 200_000;
        String run = "a" + "\ud834\udd6d\ud834\udd65".repeat(n) + "b";
        int[] out = assertTimeoutPreemptively(Duration.ofSeconds(30), () -> BertNormalizer.normalize(run));
        assertEquals(2 * n + 2, out.length);
        assertEquals('a', out[0]);
        for (int i = 1; i <= n; i++) assertEquals(0x1d165, out[i]);
        for (int i = n + 1; i <= 2 * n; i++) assertEquals(0x1d16d, out[i]);
        assertEquals('b', out[2 * n + 1]);
    }
}
