package org.dynamisengine.burrtoken;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Publisher tokenizer.json files with declared model-input settings (WP1) and BertNormalizer's cleaning order (WP2), on a
 * small MiniLM-shaped fixture. Every expected ID comes from the publisher library (tokenizers 0.23.3 on the same
 * fixture, with truncation and padding disabled and add_special_tokens=False), never from BurrToken.
 */
class WordPieceJsonTest {
    @TempDir Path dir;
    private static final EncodeOptions UNFRAMED = new EncodeOptions(false, true);
    private static final EncodeOptions LITERAL = new EncodeOptions(false, false);
    /** The released 2.1.0 identity of the fixture with null truncation and padding. Its rules no longer apply. */
    private static final String V1_PIN = "burr.hf-wordpiece.v1:04eb61f605263a67f1f00e3ef133d7ff4c2f9269f4751396e935dd2ee6a6ee30";
    /** BG1's identity of the same fixture (763cd21 and the 2.2.0-SNAPSHOT version commit e5796bb). Superseded by v3. */
    private static final String V2_PIN = "burr.hf-wordpiece.v2:bbb2a05dc5aecb3b7642a9cbde7a36bdd1d93197e47f47bf7d1fedb22078af1a";
    private static final String TRUNCATION = """
            {"max_length":8,"strategy":"LongestFirst","stride":0}""";
    private static final String PADDING = """
            {"strategy":{"Fixed":8},"direction":"Right","pad_to_multiple_of":null,"pad_id":0,"pad_type_id":0,\
            "pad_token":"[PAD]"}""";
    private static final String CANONICAL = """
            {"padding":{"direction":"Right","pad_id":0,"pad_to_multiple_of":null,"pad_token":"[PAD]","pad_type_id":0,\
            "strategy":{"Fixed":8}},"truncation":{"direction":"Right","max_length":8,"stride":0,"strategy":"LongestFirst"}}""";
    private static final String NONE = """
            {"padding":null,"truncation":null}""";

    private static String special(int id, String content) {
        return """
                {"id":%d,"content":"%s","single_word":false,"lstrip":false,"rstrip":false,"normalized":false,"special":true}\
                """.formatted(id, content);
    }

    /** settings: the JSON text placed before "added_tokens", such as the truncation and padding entries. */
    private static String fixture(String settings) {
        return """
                {"version":"1.0",%s"added_tokens":[%s,%s,%s,%s,%s],
                 "normalizer":{"type":"BertNormalizer","clean_text":true,"handle_chinese_chars":true,"strip_accents":null,
                  "lowercase":true},
                 "pre_tokenizer":{"type":"BertPreTokenizer"},
                 "post_processor":{"type":"TemplateProcessing",
                  "single":[{"SpecialToken":{"id":"[CLS]","type_id":0}},{"Sequence":{"id":"A","type_id":0}},
                   {"SpecialToken":{"id":"[SEP]","type_id":0}}],
                  "pair":[{"SpecialToken":{"id":"[CLS]","type_id":0}},{"Sequence":{"id":"A","type_id":0}},
                   {"SpecialToken":{"id":"[SEP]","type_id":0}},{"Sequence":{"id":"B","type_id":1}},
                   {"SpecialToken":{"id":"[SEP]","type_id":1}}],
                  "special_tokens":{"[CLS]":{"id":"[CLS]","ids":[2],"tokens":["[CLS]"]},
                   "[SEP]":{"id":"[SEP]","ids":[3],"tokens":["[SEP]"]}}},
                 "decoder":{"type":"WordPiece","prefix":"##","cleanup":true},
                 "model":{"type":"WordPiece","unk_token":"[UNK]","continuing_subword_prefix":"##",
                  "max_input_chars_per_word":100,"vocab":{"[PAD]":0,"[UNK]":1,"[CLS]":2,"[SEP]":3,"[MASK]":4,
                  "ab":5,"cd":6,"##cd":7,",":8,"\u4e2d":9,"a":10,"##b":11}}}
                """.formatted(settings, special(0, "[PAD]"), special(1, "[UNK]"), special(2, "[CLS]"),
                special(3, "[SEP]"), special(4, "[MASK]"));
    }

    private static String declared(String truncation, String padding) {
        return "\"truncation\":" + truncation + ",\"padding\":" + padding + ",";
    }

    private Path write(String name, String json) throws IOException {
        return Files.writeString(dir.resolve(name), json, StandardCharsets.UTF_8);
    }

    private static String sha256(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    @Test void declaredSettingsAreRecordedButNeverApplied() throws Exception {
        var publisher = Tokenizer.loadExperimental(write("publisher.json", fixture(declared(TRUNCATION, PADDING))));
        var nulled = Tokenizer.loadExperimental(write("nulled.json", fixture(declared("null", "null"))));
        var absent = Tokenizer.loadExperimental(write("absent.json", fixture("")));
        assertTrue(publisher.definitionId().startsWith("burr.hf-wordpiece.v3:"));
        for (var t : List.of(nulled, absent)) assertEquals(publisher.definitionId(), t.definitionId());

        var source = publisher.provenance().orElseThrow();
        assertEquals(CANONICAL, source.declaredSettings());
        assertEquals(sha256(CANONICAL), source.declaredSettingsSha256());
        assertEquals(sha256(Files.readString(dir.resolve("publisher.json"))), source.fileSha256());
        for (var t : List.of(nulled, absent)) {
            assertEquals(NONE, t.provenance().orElseThrow().declaredSettings());
            assertEquals(sha256(NONE), t.provenance().orElseThrow().declaredSettingsSha256());
            assertNotEquals(source.fileSha256(), t.provenance().orElseThrow().fileSha256());
        }
        assertNotEquals(nulled.provenance().orElseThrow().fileSha256(), absent.provenance().orElseThrow().fileSha256());
        assertTrue(Tokenizer.prepare(TokenizerDefinition.experimentalWordPiece(new String[]{"[PAD]", "[UNK]", "[CLS]",
                "[SEP]", "▁ab"}, new int[]{3, 3, 3, 3, 1}, 2, 3, 1, 0)).provenance().isEmpty());

        // Empty, short, exactly the declared 8 and over it: raw IDs only, with no padding, clipping or framing.
        Map<String, int[]> raw = new LinkedHashMap<>();
        raw.put("", new int[0]);
        raw.put("ab cd", new int[]{5, 6});
        raw.put("ab cd ab cd ab cd ab cd", new int[]{5, 6, 5, 6, 5, 6, 5, 6});
        raw.put("ab cd ab cd ab cd ab cd ab cd", new int[]{5, 6, 5, 6, 5, 6, 5, 6, 5, 6});
        for (var t : List.of(publisher, nulled, absent)) {
            for (var entry : raw.entrySet()) {
                for (var options : List.of(UNFRAMED, LITERAL)) {
                    assertArrayEquals(entry.getValue(), t.encode(entry.getKey(), options), entry.getKey());
                    assertEquals(entry.getValue().length, t.count(entry.getKey(), options));
                }
                // The default options are unchanged: RAW adds CLS as BOS and never SEP or padding.
                int[] framed = t.encode(entry.getKey(), EncodeOptions.RAW);
                assertEquals(2, framed[0]);
                assertArrayEquals(entry.getValue(), Arrays.copyOfRange(framed, 1, framed.length));
            }
        }
    }

    @Test void eachDeclaredFieldIsValidatedAndRefusalsNameTheKeyPath() throws Exception {
        var base = Tokenizer.loadExperimental(write("base.json", fixture(declared(TRUNCATION, PADDING))));
        String baseSettings = base.provenance().orElseThrow().declaredSettingsSha256();
        // Each accepted change alters only the recorded settings, never the identity.
        Map<String, String> accepted = new LinkedHashMap<>();
        accepted.put("\"max_length\":8", "\"max_length\":16");
        accepted.put("\"LongestFirst\"", "\"OnlyFirst\"");
        accepted.put("\"stride\":0", "\"stride\":7");
        accepted.put("\"stride\":0}", "\"stride\":0,\"direction\":\"Left\"}");
        accepted.put("{\"Fixed\":8}", "\"BatchLongest\"");
        accepted.put("\"direction\":\"Right\"", "\"direction\":\"Left\"");
        accepted.put("\"pad_to_multiple_of\":null", "\"pad_to_multiple_of\":8");
        accepted.put("\"pad_type_id\":0", "\"pad_type_id\":1");
        for (var entry : accepted.entrySet()) {
            String json = mutate(entry.getKey(), entry.getValue());
            var t = Tokenizer.loadExperimental(write("accepted.json", json));
            assertEquals(base.definitionId(), t.definitionId(), entry.getValue());
            assertNotEquals(baseSettings, t.provenance().orElseThrow().declaredSettingsSha256(), entry.getValue());
            assertArrayEquals(new int[]{5, 7}, t.encode("ab\u000bcd", UNFRAMED));
        }
        // Each refusal names the key path.
        Map<String, String[]> refused = new LinkedHashMap<>();
        refused.put("truncation.max_length", new String[]{"\"max_length\":8", "\"max_length\":0"});
        refused.put("truncation.max_length:", new String[]{"\"max_length\":8", "\"max_length\":\"8\""});
        refused.put("truncation.max_length: ", new String[]{"\"max_length\":8", "\"max_length\":8.0"});
        refused.put("truncation.max_length: expected", new String[]{"\"max_length\":8", "\"max_length\":2000000"});
        refused.put("truncation.strategy", new String[]{"\"LongestFirst\"", "\"Longest\""});
        refused.put("truncation.stride", new String[]{"\"stride\":0", "\"stride\":8"});
        refused.put("truncation.stride:", new String[]{"\"stride\":0", "\"stride\":-1"});
        refused.put("truncation.stride: missing", new String[]{",\"stride\":0", ""});
        refused.put("truncation.direction", new String[]{"\"stride\":0}", "\"stride\":0,\"direction\":\"Up\"}"});
        refused.put("truncation.extra: unknown key", new String[]{"\"stride\":0}", "\"stride\":0,\"extra\":1}"});
        refused.put("padding.strategy.Fixed", new String[]{"{\"Fixed\":8}", "{\"Fixed\":0}"});
        refused.put("padding.strategy", new String[]{"{\"Fixed\":8}", "\"Fixed\""});
        refused.put("padding.strategy:", new String[]{"{\"Fixed\":8}", "{\"Fixed\":8,\"Other\":1}"});
        refused.put("padding.direction", new String[]{"\"direction\":\"Right\"", "\"direction\":\"Down\""});
        refused.put("padding.pad_to_multiple_of", new String[]{"\"pad_to_multiple_of\":null", "\"pad_to_multiple_of\":0"});
        refused.put("padding.pad_id: differs", new String[]{"\"pad_id\":0", "\"pad_id\":1"});
        refused.put("padding.pad_token: must name the [PAD] control", new String[]{"\"pad_id\":0,\"pad_type_id\":0,\"pad_token\":\"[PAD]\"",
                "\"pad_id\":1,\"pad_type_id\":0,\"pad_token\":\"[UNK]\""});
        refused.put("padding.pad_token: not in the vocabulary", new String[]{"\"pad_token\":\"[PAD]\"", "\"pad_token\":\"[NONE]\""});
        refused.put("padding.pad_token: expected", new String[]{"\"pad_token\":\"[PAD]\"", "\"pad_token\":0"});
        refused.put("padding.pad_type_id", new String[]{"\"pad_type_id\":0", "\"pad_type_id\":-1"});
        refused.put("padding.pad_type_id: missing", new String[]{"\"pad_type_id\":0,", ""});
        refused.put("padding.extra: unknown key", new String[]{"\"pad_token\":\"[PAD]\"", "\"pad_token\":\"[PAD]\",\"extra\":{\"x\":1}"});
        refused.put("padding.<unprintable key>: unknown key", new String[]{"\"pad_token\":\"[PAD]\"", "\"pad_token\":\"[PAD]\",\"pad token\":1"});
        refused.put("truncation: expected an object", new String[]{TRUNCATION, "[]"});
        refused.put("truncate: unknown key", new String[]{"{\"version\":\"1.0\",", "{\"version\":\"1.0\",\"truncate\":{},"});
        refused.put("role_to_token: not supported", new String[]{"{\"version\":\"1.0\",", "{\"version\":\"1.0\",\"role_to_token\":{},"});
        refused.put("post_processor.pair", new String[]{"{\"Sequence\":{\"id\":\"B\",\"type_id\":1}}", "{\"Sequence\":{\"id\":\"B\",\"type_id\":0}}"});
        for (var entry : refused.entrySet()) {
            String json = mutate(entry.getValue()[0], entry.getValue()[1]);
            var failure = assertThrows(IOException.class, () -> Tokenizer.loadExperimental(write("refused.json", json)), entry.getKey());
            assertTrue(failure.getMessage().contains(entry.getKey().strip()), failure.getMessage());
        }
        // Declared settings stay refused outside experimental WordPiece.
        String bpe = """
                {"version":"1.0","truncation":{"max_length":8,"strategy":"LongestFirst","stride":0},
                 "pre_tokenizer":{"type":"ByteLevel","add_prefix_space":false,"use_regex":true},
                 "decoder":{"type":"ByteLevel"},"model":{"type":"BPE","vocab":{"a":0,"b":1,"ab":2},"merges":[["a","b"]]}}
                """;
        var failure = assertThrows(IOException.class, () -> Tokenizer.load(write("bpe.json", bpe)));
        assertTrue(failure.getMessage().contains("truncation: declared model-input settings"), failure.getMessage());
        assertThrows(IOException.class, () -> Tokenizer.load(write("plain.json", fixture(declared(TRUNCATION, PADDING)))));
    }

    private static String mutate(String from, String to) {
        String json = fixture(declared(TRUNCATION, PADDING));
        int at = json.indexOf(from);
        assertTrue(at >= 0 && json.indexOf(from, at + 1) < 0, from);
        return json.substring(0, at) + to + json.substring(at + from.length());
    }

    @Test void controlsAreDeletedBeforeWhitespaceIsMapped() throws IOException {
        Map<String, int[]> expected = new LinkedHashMap<>();
        expected.put("ab\u000bcd", new int[]{5, 7});
        expected.put("ab\u000ccd", new int[]{5, 7});
        expected.put("ab\u0085cd", new int[]{5, 7});
        expected.put("ab\tcd", new int[]{5, 6});
        expected.put("ab\ncd", new int[]{5, 6});
        expected.put("ab\rcd", new int[]{5, 6});
        expected.put("ab \t\r\n cd", new int[]{5, 6});
        expected.put("ab\u000b\u000b\u0085\u000ccd", new int[]{5, 7});
        expected.put("ab\u000b cd", new int[]{5, 6});
        expected.put("ab \u000bcd", new int[]{5, 6});
        expected.put("\u000b\u000c\u0085", new int[0]);
        expected.put(" \t\n", new int[0]);
        expected.put("", new int[0]);
        expected.put("ab\u0000cd", new int[]{5, 7});
        expected.put("ab\ufffdcd", new int[]{5, 7});
        expected.put("ab\u200bcd", new int[]{5, 7});
        expected.put("ab\u00adcd", new int[]{5, 7});
        expected.put("ab\ue000cd", new int[]{5, 7});
        expected.put("ab\u0378cd", new int[]{1});
        expected.put("ab,cd", new int[]{5, 8, 6});
        expected.put("ab\u4e2dcd", new int[]{5, 9, 6});
        expected.put("\u00c1B", new int[]{5});
        expected.put("a\u0301b", new int[]{5});
        expected.put("zz", new int[]{1});
        expected.put("ab zz cd", new int[]{5, 1, 6});
        expected.put("ab\u00a0cd", new int[]{5, 6});
        expected.put("ab\u3000cd", new int[]{5, 6});
        expected.put("ab\u2028cd", new int[]{5, 6});
        expected.put("ab\u001ccd", new int[]{5, 7});
        expected.put("ab".repeat(60), new int[]{1});
        for (var file : List.of(fixture(declared(TRUNCATION, PADDING)), fixture(declared("null", "null")))) {
            var t = Tokenizer.loadExperimental(write("tokenizer.json", file));
            for (var entry : expected.entrySet()) {
                for (var options : List.of(UNFRAMED, LITERAL)) {
                    assertArrayEquals(entry.getValue(), t.encode(entry.getKey(), options), entry.getKey());
                    assertEquals(entry.getValue().length, t.count(entry.getKey(), options), entry.getKey());
                }
            }
            // Special handling is unchanged: literals are controls only when parsing is requested.
            assertArrayEquals(new int[]{3}, t.encode("[SEP]", UNFRAMED));
            assertArrayEquals(new int[]{5, 3, 6}, t.encode("ab[SEP]cd", UNFRAMED));
        }
    }

    @Test void legacyIdentitiesAndPinsAreRefused() throws IOException {
        for (var file : List.of(fixture(declared(TRUNCATION, PADDING)), fixture(declared("null", "null")))) {
            var path = write("tokenizer.json", file);
            var current = Tokenizer.loadExperimental(path);
            assertTrue(current.definitionId().startsWith("burr.hf-wordpiece.v3:"));
            for (String pin : List.of(V1_PIN, V2_PIN)) {
                assertNotEquals(pin.substring(pin.indexOf(':')), current.definitionId().substring(current.definitionId().indexOf(':')));
                var failure = assertThrows(InvalidArgument.class, () -> Tokenizer.loadExperimental(path, pin));
                assertEquals(TokenizerFailure.Code.IDENTITY_MISMATCH, failure.code());
                // The digest alone, under the current schema, is refused too.
                String digestOnly = "burr.hf-wordpiece.v3" + pin.substring(pin.indexOf(':'));
                assertEquals(TokenizerFailure.Code.IDENTITY_MISMATCH, assertThrows(InvalidArgument.class,
                        () -> Tokenizer.loadExperimental(path, digestOnly)).code());
            }
            assertEquals(current.definitionId(), Tokenizer.loadExperimental(path, current.definitionId()).definitionId());
        }
    }

    @Test void ggufWordPieceKeepsLlamaCppCleaningOrder() {
        // GGUF definitions follow llama.cpp b13368, where U+000B, U+000C and U+0085 separate words.
        var t = Tokenizer.prepare(TokenizerDefinition.experimentalWordPiece(
                new String[]{"[PAD]", "[UNK]", "[CLS]", "[SEP]", "[MASK]", "▁ab", "▁cd", "cd"},
                new int[]{3, 3, 3, 3, 3, 1, 1, 1}, 2, 3, 1, 0));
        // BG2 leaves the GGUF route and its identity exactly as BG1 had them.
        assertEquals(TokenizerDefinition.WORDPIECE_SCHEMA + ":65fa938b578d259e7a028d57d6ed5f9f74225cfcb54ace23f9c604d4e6ce2223",
                t.definitionId());
        assertArrayEquals(new int[]{5, 6}, t.encode("ab▁cd", UNFRAMED));
        for (String text : List.of("ab\u000bcd", "ab\u000ccd", "ab\u0085cd", "ab\tcd"))
            assertArrayEquals(new int[]{5, 6}, t.encode(text, UNFRAMED), text);
        assertArrayEquals(new int[]{5, 7}, t.encode("ab\u0000cd", UNFRAMED));
    }
}
