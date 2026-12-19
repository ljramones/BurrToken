package org.dynamisengine.burrtoken;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The general byte-level families. Their IDs are checked against llama.cpp in qualification/profiles. */
class ProfileTest {
    private static final String G = "Ġ"; // the byte-level form of a space

    /** Bytes, a few merges, an end token, a user-defined token, and optionally no token for byte 4. */
    private static TokenizerDefinition definition(String pre, Map<String, Boolean> flags, boolean missingByte, String... extra) {
        var tokens = new ArrayList<String>();
        int next = 256;
        for (int b = 0; b < 256; b++) {
            boolean visible = (b >= 33 && b <= 126) || (b >= 161 && b <= 172) || b >= 174;
            tokens.add(Character.toString(visible ? b : next++));
        }
        // The last three make piece boundaries visible: they join characters that the rules keep apart.
        String[] merges = {"h e", G + " t", G + "t he", "1 2", "o W", "' S", "3 4"};
        for (int i = 0; i < 4; i++) tokens.add(merges[i].replace(" ", ""));
        tokens.add("<|endoftext|>");
        tokens.add("<tool>");
        tokens.addAll(List.of(extra));
        tokens.addAll(List.of("oW", "'S", "34"));
        int[] types = new int[tokens.size()];
        Arrays.fill(types, 1);
        types[260] = 3;
        types[261] = 4;
        if (missingByte) types[4] = 5;
        return new TokenizerDefinition("gpt2", pre, flags, tokens.toArray(String[]::new), types, merges, 260, 260);
    }

    private static Tokenizer prepare(String pre) { return Tokenizer.prepare(definition(pre, Map.of(), false)); }

    @Test void familiesSplitTheirOwnWay() {
        var gpt2 = prepare("gpt-2");
        var smollm = prepare("smollm");
        var plain = new EncodeOptions(false, false);
        assertArrayEquals(new int[] {258}, gpt2.encode(" the", plain));
        assertArrayEquals(new int[] {'t', 256}, gpt2.encode("the", plain));
        assertArrayEquals(new int[] {259, '3'}, gpt2.encode("123", plain));
        assertArrayEquals(new int[] {'1', '2', '3'}, smollm.encode("123", plain), "SmolLM2 splits every digit first");
        assertArrayEquals(new int[] {260, 258}, gpt2.encode(" the", new EncodeOptions(true, false)));
        assertNotEquals(Tokenizer.EncoderPath.REFERENCE, gpt2.encoderPath());
        assertNotEquals(Tokenizer.EncoderPath.REFERENCE, smollm.encoderPath());
        assertEquals(Tokenizer.EncoderPath.REFERENCE, prepare("qwen2").encoderPath(), "no packed rules for this family yet");
        assertArrayEquals(gpt2.encode("the 12", plain), gpt2.newEncoder().encode("the 12", plain));
        assertArrayEquals(gpt2.encode("the 12", plain), gpt2.newEncoder(gpt2.newWordTable(1)).encode("the 12", plain),
                "a word table is accepted, as for Llama data outside the packed layout, and the reference ignores it");
    }

    @Test void packedEncoderMatchesTheReference() {
        String[] texts = {"x'S\u00E9", "x'S", "'S\u00E9", "x's\u00E9", "12345", "a 12345", "'S", "\u00E9'S\u00E9 34",
                "", " ", "the 12345 the", "  the\n\n 1x2 ", "don't 's 'S x're", "\t the", "a\u00A0the", "\u00E9t\u00E9 2\u00B2",
                " !!the  ", "the  ", "1 2  3", "\u4E2D\u6587 the", "HelloWorld 12 the", "x\r\n\r\n  y", "\uD83D\uDE00 the"};
        for (String pre : List.of("gpt-2", "smollm")) {
            var tokenizer = prepare(pre);
            for (String text : texts) {
                for (var options : List.of(new EncodeOptions(false, false), new EncodeOptions(true, true))) {
                    assertArrayEquals(tokenizer.encodeReference(text, options), tokenizer.encode(text, options), pre + " " + text);
                }
            }
            var encoder = tokenizer.newEncoder();
            for (String text : texts) assertArrayEquals(tokenizer.encodeReference(text, EncodeOptions.RAW), encoder.encode(text, EncodeOptions.RAW));
        }
        var missing = Tokenizer.prepare(definition("smollm", Map.of(), true));
        assertNotEquals(Tokenizer.EncoderPath.REFERENCE, missing.encoderPath());
        assertArrayEquals(new int[] {'a', 'b', 258}, missing.encode("a\u0004b the", new EncodeOptions(false, false, true)));
        assertThrows(IllegalArgumentException.class, () -> missing.encode("a\u0004b", new EncodeOptions(false, false)));
    }

    @Test void qwenAndGptOssRules() {
        var plain = new EncodeOptions(false, false);
        int ow = 262;
        assertTrue(Arrays.stream(prepare("gpt-2").encode("HelloWorld", plain)).anyMatch(id -> id == ow));
        assertTrue(Arrays.stream(prepare("qwen2").encode("HelloWorld", plain)).anyMatch(id -> id == ow));
        assertFalse(Arrays.stream(prepare("gpt-4o").encode("HelloWorld", plain)).anyMatch(id -> id == ow),
                "o200k splits a word where a capital follows lower case");
        assertArrayEquals(new int[] {'1', '2', '3'}, prepare("qwen2").encode("123", plain), "Qwen splits every digit");
        int digits34 = 264;
        assertArrayEquals(new int[] {259, digits34, '5'}, prepare("gpt-2").encode("12345", plain), "GPT-2 keeps a digit run whole");
        assertArrayEquals(new int[] {259, digits34, '5'}, prepare("gpt-2").encodeReference("12345", plain));
        assertArrayEquals(new int[] {259, '3', '4', '5'}, prepare("gpt-4o").encode("12345", plain), "o200k cuts digits in threes");
        assertArrayEquals(new int[] {'x', '\'', 'S'}, prepare("gpt-2").encode("x'S", plain), "contractions are lower case only");
        assertArrayEquals(new int[] {'x', '\'', 'S', 0xC3, 0xA9}, Arrays.stream(prepare("gpt-2").encode("x'S\u00E9", plain))
                .map(id -> id < 256 ? byteOf(prepare("gpt-2"), id) : id).toArray());
        assertArrayEquals(new int[] {259, '3'}, prepare("gpt-4o").encode("123", plain), "o200k keeps up to three digits");
        assertEquals("a .", prepare("qwen2").decode(prepare("qwen2").encode("a .", plain), false));
    }

    private static int byteOf(Tokenizer tokenizer, int id) { return tokenizer.tokenBytes(id, false)[0] & 255; }

    @Test void specialTokensFollowLlamaCpp() {
        var gpt2 = prepare("gpt-2");
        var raw = new EncodeOptions(false, false);
        int[] literal = gpt2.encode("<|endoftext|>", raw);
        assertTrue(literal.length > 1, "a control token is text unless special parsing is on");
        assertArrayEquals(new int[] {260}, gpt2.encode("<|endoftext|>", new EncodeOptions(false, true)));
        assertArrayEquals(new int[] {261, 258}, gpt2.encode("<tool> the", raw), "a user-defined token is always split");
        assertTrue(gpt2.isEndOfGeneration(260));
        assertEquals("<tool>", gpt2.decode(new int[] {261}, false));
        assertEquals("", gpt2.decode(new int[] {260}, false));
        assertEquals("<|endoftext|>", gpt2.decode(new int[] {260}, true));
        assertTrue(prepare("gpt-2").isEndOfGeneration(260));
        var named = Tokenizer.prepare(definition("gpt-2", Map.of(), false, "</s>"));
        assertTrue(named.isEndOfGeneration(262), "llama.cpp treats </s> as a control end token by name");
        assertArrayEquals(new int[] {262}, named.encode("</s>", new EncodeOptions(false, true)));
        var ambiguous = definition("gpt-2", Map.of(), false, "<|fim_prefix|>", "<PRE>");
        assertThrows(IllegalArgumentException.class, () -> Tokenizer.prepare(ambiguous),
                "llama.cpp picks one of two spellings by hash order");
    }

    /** These families decode the bytes and take the String path, with failures placed in the caller's bytes. */
    @Test void utf8MatchesTheStringPathInEveryFamily() {
        var plain = new EncodeOptions(false, false);
        var controls = new EncodeOptions(true, true);
        for (String pre : new String[] {"gpt-2", "smollm", "qwen2", "gpt-4o"}) {
            var tokenizer = Tokenizer.prepare(definition(pre, Map.of(), false));
            for (String text : new String[] {"", " the 1234 HelloWorld", "é中🚀 <|endoftext|> <tool>x", "'S oW 12345"}) {
                byte[] bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                for (var options : new EncodeOptions[] {plain, controls}) {
                    assertArrayEquals(tokenizer.encode(text, options), tokenizer.encodeUtf8(bytes, 0, bytes.length, options), pre);
                    assertArrayEquals(tokenizer.encode(text, options), tokenizer.newEncoder().encodeUtf8(bytes, 0, bytes.length, options), pre);
                }
            }
            byte[] broken = {'a', 'b', (byte) 0xc3, 'c'};
            var failure = assertInstanceOf(TokenizerFailure.class,
                    assertThrows(IllegalArgumentException.class, () -> tokenizer.encodeUtf8(broken, 1, 3, plain)));
            assertEquals(TokenizerFailure.Code.MALFORMED_INPUT, failure.code(), pre);
            assertEquals(TokenizerFailure.Unit.UTF8_INDEX, failure.unit(), pre);
            assertEquals(1, failure.position(), pre);
        }
        var missing = Tokenizer.prepare(definition("smollm", Map.of(), true));
        String text = "é中\u0004b";
        byte[] bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var failure = assertInstanceOf(TokenizerFailure.class,
                assertThrows(IllegalArgumentException.class, () -> missing.encodeUtf8(bytes, 0, bytes.length, plain)));
        assertEquals(TokenizerFailure.Code.UNREPRESENTABLE_INPUT, failure.code());
        assertEquals(TokenizerFailure.Unit.UTF8_INDEX, failure.unit());
        assertEquals(5, failure.position(), "after two bytes of é and three of 中");
        var skip = new EncodeOptions(false, false, true);
        assertArrayEquals(missing.encode(text, skip), missing.encodeUtf8(bytes, 0, bytes.length, skip));

        // The review's mapping: after é😀 the String path counts 3 and the byte path 6, also after a control token.
        String[] texts = {"é😀\u0004", "é😀<|endoftext|>中\u0004"};
        long[] utf16 = {3, 17}, utf8 = {6, 22};
        for (int i = 0; i < texts.length; i++) {
            String t = texts[i];
            byte[] b = t.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            var parse = new EncodeOptions(false, true);
            var fromString = assertInstanceOf(TokenizerFailure.class, assertThrows(IllegalArgumentException.class, () -> missing.encode(t, parse)));
            var fromBytes = assertInstanceOf(TokenizerFailure.class,
                    assertThrows(IllegalArgumentException.class, () -> missing.encodeUtf8(b, 0, b.length, parse)));
            assertEquals(TokenizerFailure.Unit.UTF16_INDEX, fromString.unit());
            assertEquals(utf16[i], fromString.position(), t);
            assertEquals(TokenizerFailure.Unit.UTF8_INDEX, fromBytes.unit());
            assertEquals(utf8[i], fromBytes.position(), t);
        }

        // After a refusal, a kept encoder gives what a fresh one gives, and an earlier result is untouched.
        var kept = missing.newEncoder();
        byte[] good = " the 1234 é中🚀".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        int[] first = kept.encodeUtf8(good, 0, good.length, plain), copy = first.clone();
        assertThrows(IllegalArgumentException.class, () -> kept.encodeUtf8(bytes, 0, bytes.length, plain));
        assertArrayEquals(missing.newEncoder().encodeUtf8(good, 0, good.length, plain), kept.encodeUtf8(good, 0, good.length, plain));
        assertArrayEquals(copy, first);
    }

    @Test void missingBytesAreRefusedUnlessSkipped() {
        var tokenizer = Tokenizer.prepare(definition("smollm", Map.of(), true));
        var failure = assertThrows(IllegalArgumentException.class, () -> tokenizer.encode("a\u0004b", new EncodeOptions(false, false)));
        assertEquals(TokenizerFailure.Code.UNREPRESENTABLE_INPUT, ((TokenizerFailure) failure).code());
        assertEquals(1, ((TokenizerFailure) failure).position());
        assertArrayEquals(new int[] {'a', 'b'}, tokenizer.encode("a\u0004b", new EncodeOptions(false, false, true)));
        assertArrayEquals(new int[] {'a', 'b'}, tokenizer.encode("ab", new EncodeOptions(false, false)));
        var surrogate = assertThrows(IllegalArgumentException.class, () -> tokenizer.encode("a\uD800", new EncodeOptions(false, false)));
        assertEquals(TokenizerFailure.Code.MALFORMED_INPUT, ((TokenizerFailure) surrogate).code());
    }

    @Test void decodingTidiesSpacesOnlyWhereTheFamilyDoes() {
        int[] ids = prepare("gpt-2").encode("a .", new EncodeOptions(false, false));
        assertEquals("a.", prepare("gpt-2").decode(ids, false));
        assertEquals("a .", prepare("smollm").decode(ids, false));
        assertEquals("a .", Tokenizer.prepare(definition("gpt-2", Map.of("clean_spaces", false), false)).decode(ids, false));
        var stream = prepare("smollm").newDecoder(false);
        assertEquals("a .", stream.accept(ids) + stream.finish());
    }

    @Test void identityCoversFamilyAndSettings() {
        String gpt2 = prepare("gpt-2").definitionId();
        assertTrue(gpt2.startsWith(TokenizerDefinition.BPE_SCHEMA + ":"));
        assertNotEquals(gpt2, prepare("smollm").definitionId());
        assertNotEquals(gpt2, Tokenizer.prepare(definition("gpt-2", Map.of("add_bos_token", true), false)).definitionId());
        assertEquals(gpt2, prepare("gpt-2").definitionId());
    }

    @Test void unsupportedDefinitionsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> Tokenizer.prepare(definition("qwen-unknown", Map.of(), false)));
        assertThrows(IllegalArgumentException.class, () -> Tokenizer.prepare(definition("gpt-2", Map.of("add_space_prefix", true), false)));
        assertThrows(IllegalArgumentException.class, () -> Tokenizer.prepare(definition("gpt-2", Map.of("normalizer.lowercase", true), false)));
        assertThrows(IllegalArgumentException.class, () -> new TokenizerDefinition("llama", "gpt-2", Map.of(),
                new String[] {"a"}, new int[] {1}, new String[0], 0, 0));
    }
}
