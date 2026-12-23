package org.dynamisengine.burrtoken;

import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class PackedOssTest {
    // Compare boundaries independently of merge rules. Different splits can produce identical IDs.
    private static void boundaries(String text) {
        byte[] bytes = text.getBytes(UTF_8);
        int[] cps = text.codePoints().toArray();
        var classes = new StringBuilder();
        for (int cp : cps) classes.append(Profile.standIn(cp));
        var matcher = Profile.GENERAL.get("gpt-4o").compiled[0].pattern().matcher(classes);
        int scalar = 0, start = 0;
        while (matcher.find()) {
            assertEquals(scalar, matcher.start());
            int end = start;
            while (scalar < matcher.end()) {
                int cp = cps[scalar++];
                end += cp < 128 ? 1 : cp < 2048 ? 2 : cp < 65536 ? 3 : 4;
            }
            assertEquals(end, PackedEncoder.ossEnd(bytes, start, bytes.length, false), text);
            if (PackedEncoder.vectorModule())
                assertEquals(end, PackedEncoder.ossEnd(bytes, start, bytes.length, true), text);
            start = end;
        }
        assertEquals(bytes.length, start);
    }

    @Test void checksCaseTransitionsMarksContractionsAndSlashTails() {
        for (String item : List.of(" A中BB", "A中BBc", "A中BB's", "A\u0301BC", "\u0301ABC",
                " aABCd's", "hello'VEworld", "'re'S", "ĀaÖX", "a中文A", "𝔘ABＣ",
                "!?\r\n//A", "  \t\r\n /!\r///", " 12345Ⅶ١٢９", "!!\u0301a", "\u0085東京!")) {
            boundaries(item);
        }
        for (int n = 1; n <= 130; n++) {
            boundaries("a".repeat(n) + "Z".repeat(n) + "world'LL!" + "９".repeat(n));
            boundaries("X".repeat(n) + "é" + "B".repeat(n) + "🌊\r\n");
        }
    }

    @Test void generatedBoundariesMatchCollapsedClassRegex() {
        var random = new Random(20261223);
        var pool = List.of("a", "Az", "ABC", "the", "longlowercaseletters", "'s", "'Re", "'", "T", "'D",
                "123", "٣", "Ⅶ", "🚀", "中", "É", "α", "א", "\u0301", "\u200d", "あ", "\u0000", "\t",
                " ", "  ", "\r", "\n", "\r\n", "\u2003", "\u000b", "?", "$", "/", "///", ".", "\uFE0F");
        for (int i = 0; i < 4000; i++) {
            var text = new StringBuilder();
            for (int j = 0; j < i % 81; j++) text.append(pool.get(random.nextInt(pool.size())));
            boundaries(text.toString());
        }
    }

    @Test void preservesSpecialsAndFallbackEligibility() {
        var d = ProfileTest.definition("gpt-4o", Map.of(), false, "<|channel|>", "<|message|>");
        var t = Tokenizer.prepare(d);
        assertNotEquals(Tokenizer.EncoderPath.REFERENCE, t.encoderPath());
        for (boolean parse : List.of(false, true)) {
            var options = new EncodeOptions(true, parse);
            assertEquals(Tokenizer.Utf8Path.DIRECT, t.utf8Path(options));
            var text = "<|channel|>HelloWorld<|message|>he'S<|endoftext|>";
            var bytes = text.getBytes(UTF_8);
            assertArrayEquals(t.encodeReference(text, options), t.encodeUtf8(bytes, 0, bytes.length, options));
        }
        var fallback = Tokenizer.prepare(ProfileTest.definition("gpt-4o", Map.of(), false, "unreachable"));
        assertEquals(Tokenizer.EncoderPath.REFERENCE, fallback.encoderPath());
        assertEquals(Tokenizer.Utf8Path.DECODE_TO_STRING, fallback.utf8Path(EncodeOptions.RAW));
    }
}
