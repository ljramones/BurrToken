package org.dynamisengine.burrtoken;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Single-sentence model inputs (BG3). Every expected array, length and flag comes from tokenizers 0.23.3 on the fixture
 * below with {@code enable_truncation(max_length=L, strategy="longest_first", direction="right")},
 * {@code enable_padding(length=L, pad_id=0)} and {@code add_special_tokens=True}. P is the reference's default
 * ({@code encode_special_tokens=False}, BurrToken {@code parseSpecial=true}); L is the literal mode. Arrays are
 * run-length encoded: {@code 8x125} is 125 copies of 8.
 */
class ModelInputsTest {
    @TempDir Path dir;
    static final boolean P = true, L = false;

    private static String special(int id, String content) {
        return """
                {"id":%d,"content":"%s","single_word":false,"lstrip":false,"rstrip":false,"normalized":false,"special":true}\
                """.formatted(id, content);
    }

    static final String SINGLE = """
            [{"SpecialToken":{"id":"[CLS]","type_id":0}},{"Sequence":{"id":"A","type_id":0}},\
            {"SpecialToken":{"id":"[SEP]","type_id":0}}]""";
    static final String PAIR = """
            [{"SpecialToken":{"id":"[CLS]","type_id":0}},{"Sequence":{"id":"A","type_id":0}},\
            {"SpecialToken":{"id":"[SEP]","type_id":0}},{"Sequence":{"id":"B","type_id":1}},\
            {"SpecialToken":{"id":"[SEP]","type_id":1}}]""";

    static String template(String pair) {
        return """
                {"type":"TemplateProcessing","single":%s,"pair":%s,
                 "special_tokens":{"[CLS]":{"id":"[CLS]","ids":[2],"tokens":["[CLS]"]},
                  "[SEP]":{"id":"[SEP]","ids":[3],"tokens":["[SEP]"]}}}""".formatted(SINGLE, pair);
    }

    static String fixture(String postProcessor) {
        return """
                {"version":"1.0","truncation":null,"padding":null,"added_tokens":[%s,%s,%s,%s,%s],
                 "normalizer":{"type":"BertNormalizer","clean_text":true,"handle_chinese_chars":true,"strip_accents":null,
                  "lowercase":true},
                 "pre_tokenizer":{"type":"BertPreTokenizer"},
                 "post_processor":%s,
                 "decoder":{"type":"WordPiece","prefix":"##","cleanup":true},
                 "model":{"type":"WordPiece","unk_token":"[UNK]","continuing_subword_prefix":"##",
                  "max_input_chars_per_word":100,"vocab":{"[PAD]":0,"[UNK]":1,"[CLS]":2,"[SEP]":3,"[MASK]":4,
                  "a":5,"b":6,"##b":7,"x":8,"y":9,"hello":10,"world":11,"##s":12,",":13,"[":14,"]":15,"pad":16,
                  "sep":17,"cls":18,"mask":19,"unk":20,"!":21,"'":22,"t":23,"don":24,"\u4e2d":25,"##a":26}}}
                """.formatted(special(0, "[PAD]"), special(1, "[UNK]"), special(2, "[CLS]"), special(3, "[SEP]"),
                special(4, "[MASK]"), postProcessor);
    }

    Tokenizer load(String postProcessor) throws IOException {
        return Tokenizer.loadExperimental(Files.writeString(dir.resolve("tokenizer.json"), fixture(postProcessor),
                StandardCharsets.UTF_8));
    }

    static String words(int n, String word) {
        return String.join(" ", java.util.Collections.nCopies(n, word));
    }

    static int[] rle(String encoded) {
        var out = new ArrayList<Integer>();
        for (String part : encoded.split(",")) {
            int x = part.indexOf('x');
            int value = Integer.parseInt(x < 0 ? part : part.substring(0, x)), count = x < 0 ? 1 : Integer.parseInt(part.substring(x + 1));
            for (int i = 0; i < count; i++) out.add(value);
        }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    record Expected(String name, String text, int length, boolean parseSpecial, int[] ids, int[] mask, int[] types,
                    int unpadded, boolean truncated) { }

    private final List<Expected> singles = new ArrayList<>();

    void single(String name, String text, int length, boolean parseSpecial, String ids, String mask, String types,
                int unpadded, boolean truncated) {
        singles.add(new Expected(name, text, length, parseSpecial, rle(ids), rle(mask), rle(types), unpadded, truncated));
    }

    static void assertMatches(Expected e, ModelInput m) {
        String where = e.name() + (e.parseSpecial() ? " P" : " L") + " @" + e.length();
        assertArrayEquals(e.ids(), m.inputIds(), where + " ids");
        assertArrayEquals(e.mask(), m.attentionMask(), where + " mask");
        assertArrayEquals(e.types(), m.tokenTypeIds(), where + " types");
        assertEquals(e.length(), m.width(), where + " width");
        assertEquals(e.unpadded(), m.length(), where + " length");
        assertEquals(Arrays.stream(e.mask()).sum(), m.length(), where + " mask sum");
        assertEquals(e.truncated(), m.truncated(), where + " truncated");
    }

    @Test void singleSentencesMatchTheReference() throws IOException {
        single("empty", "", 4, P, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("empty", "", 4, L, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("space", " ", 4, P, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("space", " ", 4, L, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("tab", "\t", 4, P, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("tab", "\t", 4, L, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("lf", "\n", 4, P, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("lf", "\n", 4, L, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("cr", "\r", 4, P, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("cr", "\r", 4, L, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("ws-mix", " \t\n\r ", 4, P, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("ws-mix", " \t\n\r ", 4, L, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("three@2", "a b x", 2, P, "2,3", "1x2", "0x2", 2, true);
        single("three@2", "a b x", 2, L, "2,3", "1x2", "0x2", 2, true);
        single("three@3", "a b x", 3, P, "2,5,3", "1x3", "0x3", 3, true);
        single("three@3", "a b x", 3, L, "2,5,3", "1x3", "0x3", 3, true);
        single("three@4", "a b x", 4, P, "2,5,6,3", "1x4", "0x4", 4, true);
        single("three@4", "a b x", 4, L, "2,5,6,3", "1x4", "0x4", 4, true);
        single("three@5", "a b x", 5, P, "2,5,6,8,3", "1x5", "0x5", 5, false);
        single("three@5", "a b x", 5, L, "2,5,6,8,3", "1x5", "0x5", 5, false);
        single("three@8", "a b x", 8, P, "2,5,6,8,3,0x3", "1x5,0x3", "0x8", 5, false);
        single("three@8", "a b x", 8, L, "2,5,6,8,3,0x3", "1x5,0x3", "0x8", 5, false);
        single("x125@128", words(125, "x"), 128, P, "2,8x125,3,0", "1x127,0", "0x128", 127, false);
        single("x125@128", words(125, "x"), 128, L, "2,8x125,3,0", "1x127,0", "0x128", 127, false);
        single("x126@128", words(126, "x"), 128, P, "2,8x126,3", "1x128", "0x128", 128, false);
        single("x126@128", words(126, "x"), 128, L, "2,8x126,3", "1x128", "0x128", 128, false);
        single("x127@128", words(127, "x"), 128, P, "2,8x126,3", "1x128", "0x128", 128, true);
        single("x127@128", words(127, "x"), 128, L, "2,8x126,3", "1x128", "0x128", 128, true);
        single("word99", "a".repeat(99), 128, P, "2,5,26x98,3,0x27", "1x101,0x27", "0x128", 101, false);
        single("word99", "a".repeat(99), 128, L, "2,5,26x98,3,0x27", "1x101,0x27", "0x128", 101, false);
        single("word100", "a".repeat(100), 128, P, "2,5,26x99,3,0x26", "1x102,0x26", "0x128", 102, false);
        single("word100", "a".repeat(100), 128, L, "2,5,26x99,3,0x26", "1x102,0x26", "0x128", 102, false);
        single("word101", "a".repeat(101), 8, P, "2,1,3,0x5", "1x3,0x5", "0x8", 3, false);
        single("word101", "a".repeat(101), 8, L, "2,1,3,0x5", "1x3,0x5", "0x8", 3, false);
        single("unknown", "zzz hello", 6, P, "2,1,10,3,0x2", "1x4,0x2", "0x6", 4, false);
        single("unknown", "zzz hello", 6, L, "2,1,10,3,0x2", "1x4,0x2", "0x6", 4, false);
        single("partial-unk", "helloq worlds", 6, P, "2,1,11,12,3,0", "1x5,0", "0x6", 5, false);
        single("partial-unk", "helloq worlds", 6, L, "2,1,11,12,3,0", "1x5,0", "0x6", 5, false);
        single("contraction", "don't, hello!", 10, P, "2,24,22,23,13,10,21,3,0x2", "1x8,0x2", "0x10", 8, false);
        single("contraction", "don't, hello!", 10, L, "2,24,22,23,13,10,21,3,0x2", "1x8,0x2", "0x10", 8, false);
        single("cjk", "\u4e2d\u4e2da", 8, P, "2,25x2,5,3,0x3", "1x5,0x3", "0x8", 5, false);
        single("cjk", "\u4e2d\u4e2da", 8, L, "2,25x2,5,3,0x3", "1x5,0x3", "0x8", 5, false);
        single("pad-in-content", "a [PAD] b", 8, P, "2,5,0,6,3,0x3", "1x5,0x3", "0x8", 5, false);
        single("pad-in-content", "a [PAD] b", 8, L, "2,5,14,16,15,6,3,0", "1x7,0", "0x8", 7, false);
        single("repeated-specials", "[SEP] [SEP] [PAD] [CLS]", 8, P, "2,3x2,0,2,3,0x2", "1x6,0x2", "0x8", 6, false);
        single("repeated-specials", "[SEP] [SEP] [PAD] [CLS]", 8, L, "2,14,17,15,14,17,15,3", "1x8", "0x8", 8, true);
        single("pads", words(10, "[PAD]"), 8, P, "2,0x6,3", "1x8", "0x8", 8, true);
        single("pads", words(10, "[PAD]"), 8, L, "2,14,16,15,14,16,15,3", "1x8", "0x8", 8, true);
        single("mask-unk", "[MASK] [UNK] [mask]", 8, P, "2,4,1,14,19,15,3,0", "1x7,0", "0x8", 7, false);
        single("mask-unk", "[MASK] [UNK] [mask]", 8, L, "2,14,19,15,14,20,15,3", "1x8", "0x8", 8, true);
        single("spaced", "[ SEP ]", 8, P, "2,14,17,15,3,0x3", "1x5,0x3", "0x8", 5, false);
        single("spaced", "[ SEP ]", 8, L, "2,14,17,15,3,0x3", "1x5,0x3", "0x8", 5, false);
        single("u0000-alone", "\u0000", 4, P, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("u0000-alone", "\u0000", 4, L, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("u0000-mid", "a\u0000b", 6, P, "2,5,7,3,0x2", "1x4,0x2", "0x6", 4, false);
        single("u0000-mid", "a\u0000b", 6, L, "2,5,7,3,0x2", "1x4,0x2", "0x6", 4, false);
        single("uFFFD-alone", "\ufffd", 4, P, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("uFFFD-alone", "\ufffd", 4, L, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("uFFFD-mid", "a\ufffdb", 6, P, "2,5,7,3,0x2", "1x4,0x2", "0x6", 4, false);
        single("uFFFD-mid", "a\ufffdb", 6, L, "2,5,7,3,0x2", "1x4,0x2", "0x6", 4, false);
        single("u00AD-alone", "\u00ad", 4, P, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("u00AD-alone", "\u00ad", 4, L, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("u00AD-mid", "a\u00adb", 6, P, "2,5,7,3,0x2", "1x4,0x2", "0x6", 4, false);
        single("u00AD-mid", "a\u00adb", 6, L, "2,5,7,3,0x2", "1x4,0x2", "0x6", 4, false);
        single("u200B-alone", "\u200b", 4, P, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("u200B-alone", "\u200b", 4, L, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("u200B-mid", "a\u200bb", 6, P, "2,5,7,3,0x2", "1x4,0x2", "0x6", 4, false);
        single("u200B-mid", "a\u200bb", 6, L, "2,5,7,3,0x2", "1x4,0x2", "0x6", 4, false);
        single("uFEFF-alone", "\ufeff", 4, P, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("uFEFF-alone", "\ufeff", 4, L, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("uFEFF-mid", "a\ufeffb", 6, P, "2,5,7,3,0x2", "1x4,0x2", "0x6", 4, false);
        single("uFEFF-mid", "a\ufeffb", 6, L, "2,5,7,3,0x2", "1x4,0x2", "0x6", 4, false);
        single("u000B-alone", "\u000b", 4, P, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("u000B-alone", "\u000b", 4, L, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("u000B-mid", "a\u000bb", 6, P, "2,5,7,3,0x2", "1x4,0x2", "0x6", 4, false);
        single("u000B-mid", "a\u000bb", 6, L, "2,5,7,3,0x2", "1x4,0x2", "0x6", 4, false);
        single("u000C-alone", "\u000c", 4, P, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("u000C-alone", "\u000c", 4, L, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("u000C-mid", "a\u000cb", 6, P, "2,5,7,3,0x2", "1x4,0x2", "0x6", 4, false);
        single("u000C-mid", "a\u000cb", 6, L, "2,5,7,3,0x2", "1x4,0x2", "0x6", 4, false);
        single("u0085-alone", "\u0085", 4, P, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("u0085-alone", "\u0085", 4, L, "2,3,0x2", "1x2,0x2", "0x4", 2, false);
        single("u0085-mid", "a\u0085b", 6, P, "2,5,7,3,0x2", "1x4,0x2", "0x6", 4, false);
        single("u0085-mid", "a\u0085b", 6, L, "2,5,7,3,0x2", "1x4,0x2", "0x6", 4, false);
        assertEquals(84, singles.size());
        ModelInputs inputs = load(template(PAIR)).modelInputs();
        for (Expected e : singles) {
            var options = ModelInputOptions.truncating(e.length()).withParseSpecial(e.parseSpecial());
            assertMatches(e, inputs.single(e.text(), options));
            // Refusing gives the same arrays when the content fits, and refuses exactly when the reference truncated.
            var refusing = ModelInputOptions.refusing(e.length()).withParseSpecial(e.parseSpecial());
            if (e.truncated()) {
                var failure = assertThrows(IllegalArgumentException.class, () -> inputs.single(e.text(), refusing));
                assertEquals(TokenizerFailure.Code.LIMIT_EXCEEDED, ((TokenizerFailure) failure).code(), e.name());
            } else {
                assertMatches(e, inputs.single(e.text(), refusing));
            }
        }
    }

    @Test void contentIsExactlyTheUnframedEncoding() throws IOException {
        Tokenizer tokenizer = load(template(PAIR));
        ModelInputs inputs = tokenizer.modelInputs();
        for (String text : List.of("hello world, don't!", "a [PAD] b [SEP]", "\u4e2d a b", "")) {
            for (boolean parse : List.of(true, false)) {
                int[] content = tokenizer.encode(text, new EncodeOptions(false, parse));
                int[] ids = inputs.single(text, ModelInputOptions.truncating(64).withParseSpecial(parse)).inputIds();
                assertEquals(2, ids[0]);
                assertArrayEquals(content, Arrays.copyOfRange(ids, 1, 1 + content.length));
                assertEquals(3, ids[1 + content.length]);
                // encode, count and RAW are unchanged: RAW still adds [CLS] only.
                assertEquals(content.length, tokenizer.count(text, new EncodeOptions(false, parse)));
                int[] raw = tokenizer.encode(text, EncodeOptions.RAW);
                assertEquals(2, raw[0]);
                assertEquals(tokenizer.encode(text, new EncodeOptions(false, false)).length + 1, raw.length);
            }
        }
    }

    @Test void lengthsAndArgumentsAreChecked() throws IOException {
        ModelInputs inputs = load(template(PAIR)).modelInputs();
        for (int bad : new int[]{0, -1, Integer.MIN_VALUE, ModelInputOptions.MAX_LENGTH + 1, Integer.MAX_VALUE}) {
            var failure = assertThrows(IllegalArgumentException.class, () -> ModelInputOptions.truncating(bad));
            assertEquals(TokenizerFailure.Code.INCOMPATIBLE_OPTIONS, ((TokenizerFailure) failure).code());
        }
        var below = assertThrows(IllegalArgumentException.class, () -> inputs.single("a", ModelInputOptions.truncating(1)));
        assertEquals(TokenizerFailure.Code.INCOMPATIBLE_OPTIONS, ((TokenizerFailure) below).code());
        assertThrows(NullPointerException.class, () -> inputs.single(null, ModelInputOptions.truncating(8)));
        assertThrows(NullPointerException.class, () -> inputs.single("a", null));
        assertThrows(NullPointerException.class, () -> new ModelInputOptions(8, null, false));
        var malformed = assertThrows(IllegalArgumentException.class,
                () -> inputs.single("a\ud800b", ModelInputOptions.truncating(8)));
        assertEquals(TokenizerFailure.Code.MALFORMED_INPUT, ((TokenizerFailure) malformed).code());
        var refused = assertThrows(IllegalArgumentException.class, () -> inputs.single("a b x", ModelInputOptions.refusing(4)));
        assertEquals(TokenizerFailure.Code.LIMIT_EXCEEDED, ((TokenizerFailure) refused).code());
        assertTrue(refused.getMessage().contains("5 positions"), refused.getMessage());
        // The largest width is accepted.
        ModelInput widest = inputs.single("a", ModelInputOptions.truncating(ModelInputOptions.MAX_LENGTH));
        assertEquals(ModelInputOptions.MAX_LENGTH, widest.width());
        assertEquals(3, widest.length());
    }

    @Test void resultsOwnTheirArrays() throws IOException {
        ModelInput m = load(template(PAIR)).modelInputs().single("a b", ModelInputOptions.truncating(6));
        int[] ids = m.inputIds(), mask = m.attentionMask(), types = m.tokenTypeIds();
        ids[0] = 99;
        mask[0] = 7;
        types[0] = 5;
        assertArrayEquals(new int[]{2, 5, 6, 3, 0, 0}, m.inputIds());
        assertArrayEquals(new int[]{1, 1, 1, 1, 0, 0}, m.attentionMask());
        assertArrayEquals(new int[6], m.tokenTypeIds());
        assertEquals(m, load(template(PAIR)).modelInputs().single("a b", ModelInputOptions.truncating(6)));
    }

    @Test void modelInputsNeedTheValidatedTemplate() throws IOException {
        // A single-only template still gives single sentences; the identity does not depend on the template kind.
        Tokenizer withPair = load(template(PAIR));
        Tokenizer singleOnly = load(template("null"));
        Tokenizer bertProcessing = load("{\"type\":\"BertProcessing\",\"sep\":[\"[SEP]\",3],\"cls\":[\"[CLS]\",2]}");
        assertEquals(withPair.definitionId(), singleOnly.definitionId());
        assertEquals(withPair.definitionId(), bertProcessing.definitionId());
        var options = ModelInputOptions.truncating(6);
        assertEquals(withPair.modelInputs().single("a b", options), singleOnly.modelInputs().single("a b", options));
        assertEquals(withPair.modelInputs().single("a b", options), bertProcessing.modelInputs().single("a b", options));
        // Without a post_processor the reference adds nothing, so there is no template to apply.
        Tokenizer none = load("null");
        assertEquals(withPair.definitionId(), none.definitionId());
        var failure = assertThrows(IllegalArgumentException.class, none::modelInputs);
        assertEquals(TokenizerFailure.Code.UNSUPPORTED_RULE, ((TokenizerFailure) failure).code());
    }
}
