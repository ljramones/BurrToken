package org.dynamisengine.burrtoken;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The packed encoder, with and without memory, must return the reference encoder's IDs. */
class EncoderTest {
    private static final int BOS = 128000;
    private static final EncodeOptions PLAIN = new EncodeOptions(false, false), CONTROLS = new EncodeOptions(true, true);
    private static final int[][] POOLS = {
        "abcABC 're0123456789\t\r\n!?é中🚀́ \u0085 　٣Ⅷ½".codePoints().toArray(),
        " \n\r\t \u000b\f".codePoints().toArray(),
        "aé中 '''.sStTmMdDrReEvVlLſK".codePoints().toArray(),
        "!!.\n\n\r  a1".codePoints().toArray(),
        "?é🚀? a".codePoints().toArray(),
    };
    private static String[] vocabulary, merges;
    private static int[] types;
    private static Tokenizer tokenizer;

    /** A full-size vocabulary learned at random, so that merges of every length compete. */
    @BeforeAll static void prepare() {
        vocabulary = new String[128256];
        types = new int[vocabulary.length];
        Arrays.fill(types, 1);
        int extra = 256;
        String[] glyphs = new String[256];
        for (int b = 0; b < 256; b++) {
            boolean visible = b >= 33 && b <= 126 || b >= 161 && b <= 172 || b >= 174;
            glyphs[b] = vocabulary[b] = Character.toString(visible ? b : extra++);
        }
        var random = new Random(1);
        var seen = new HashSet<>(List.of(glyphs));
        var common = new ArrayList<String>();
        for (byte b : " etaoinshrdlu'ETA012.!\n".getBytes(StandardCharsets.UTF_8)) common.add(glyphs[b & 255]);
        // Every pair of common bytes comes first, so ordinary words merge. Later rules join what earlier ones made.
        var pairs = new ArrayList<String[]>();
        for (String left : common) for (String right : common) pairs.add(new String[]{left, right});
        Collections.shuffle(pairs, random);
        var rules = new ArrayList<String>();
        for (int id = 256; id < 60_000; ) {
            String left, right;
            if (id - 256 < pairs.size()) {
                left = pairs.get(id - 256)[0];
                right = pairs.get(id - 256)[1];
            } else {
                left = common.get(random.nextInt(common.size()));
                right = common.get(random.nextInt(common.size()));
            }
            if (left.length() + right.length() > 40 || !seen.add(left + right)) continue;
            vocabulary[id++] = left + right;
            rules.add(left + " " + right);
            if (id < 4_000 || id % 16 == 0) common.add(left + right);
        }
        for (int id = 60_000; id < vocabulary.length; id++) vocabulary[id] = "unused" + id;
        String[] names = {"<|begin_of_text|>", "<|end_of_text|>", "<|eom_id|>", "<|eot_id|>"};
        int[] ids = {BOS, 128001, 128008, 128009};
        for (int i = 0; i < ids.length; i++) {
            vocabulary[ids[i]] = names[i];
            types[ids[i]] = 3;
        }
        merges = rules.toArray(String[]::new);
        tokenizer = tokenizer(merges);
    }

    private static Tokenizer tokenizer(String[] rules) {
        return Tokenizer.prepare(new TokenizerDefinition("gpt2", "llama-bpe", Map.of(), vocabulary, types, rules,
                BOS, 128009));
    }

    private interface Encoding { int[] encode(String text, EncodeOptions options); }

    private static PackedEncoder packed(boolean vector, int bits, WordTable words) {
        return new PackedEncoder(words.vocabulary, words, bits, vector);
    }

    /** Every way to encode, on both the vector and the scalar path. */
    private static List<Encoding> encodings() {
        var all = new ArrayList<Encoding>(List.of(tokenizer::encode, tokenizer.newEncoder()::encode,
                tokenizer.newEncoder(tokenizer.newWordTable(8))::encode));
        for (boolean vector : PackedEncoder.vectorModule() ? new boolean[]{true, false} : new boolean[]{false}) {
            for (int bits : new int[]{4, PackedEncoder.MOST_RECENT_BITS}) {
                var encoder = packed(vector, bits, tokenizer.newWordTable(1));
                all.add((text, options) -> tokenizer.encode(encoder, text, options));
            }
        }
        return all;
    }

    private static void check(List<Encoding> encodings, String text, EncodeOptions options) {
        int[] expected = tokenizer.encodeReference(text, options);
        for (int i = 0; i < encodings.size(); i++) {
            for (int repeat = 0; repeat < 2; repeat++) {
                int[] actual = encodings.get(i).encode(text, options);
                if (!Arrays.equals(expected, actual)) {
                    fail("encoding " + i + " differs at " + Arrays.mismatch(expected, actual) + " in " + text);
                }
                // A caller may change its result without changing a later one.
                Arrays.fill(actual, -1);
            }
        }
    }

    @Test void theVectorPathRunsInThisBuild() {
        assertEquals(Tokenizer.EncoderPath.VECTOR, tokenizer.encoderPath());
    }

    @Test void windowEdgesMatchTheReference() {
        var encodings = encodings();
        String[] tails = {"'re  12345\t\r\n   !?\nZ", "'s's'LL'ſx", "!!\n\n \n x", " \n \t\n  y", "1234567 89", "é中 🚀́"};
        for (int n = 0; n <= 130; n++) {
            for (String fill : new String[]{"a", " ", "\n", "!", "7", "ab ", "- "}) {
                String prefix = fill.repeat(n).substring(0, n);
                for (String tail : tails) check(encodings, prefix + tail + prefix, PLAIN);
            }
        }
        for (String text : new String[]{"", "abab".repeat(2048), "=".repeat(5000) + "\n".repeat(300) + " ".repeat(300)}) {
            check(encodings, text, EncodeOptions.RAW);
        }
    }

    @Test void charactersMatchTheReference() {
        var encodings = encodings();
        for (int cp = 0; cp < 0x110000; cp++) {
            if (cp == 0xd800) cp = 0xe000;
            if (cp > 0x500 && cp % (cp < 0x10000 ? 37 : 2111) != 0) continue;
            String c = Character.toString(cp);
            check(encodings, "a" + c + "b" + c + c + " " + c + "1" + c + "\n" + c + " x'" + c, PLAIN);
        }
    }

    @Test void randomTextAndControlsMatchTheReference() {
        var encodings = encodings();
        var random = new Random(20261217);
        String letters = "etaoinshrdlu";
        for (int i = 0; i < 12_000; i++) {
            int[] pool = POOLS[random.nextInt(POOLS.length)];
            var text = new StringBuilder();
            int length = random.nextInt(i % 50 == 0 ? 600 : 100);
            for (int j = 0; j < length; j++) {
                int kind = random.nextInt(40);
                if (kind == 0) text.append("x".repeat(random.nextInt(90)));
                else if (kind == 1) text.append(i % 2 == 0 ? "<|eot_id|>" : "<|eot_id");
                else if (kind < 12) {
                    text.append(' ');
                    for (int k = random.nextInt(40); k > 0; k--) text.append(letters.charAt(random.nextInt(letters.length())));
                } else text.appendCodePoint(pool[random.nextInt(pool.length)]);
            }
            check(encodings, text.toString(), i % 3 == 0 ? CONTROLS : EncodeOptions.RAW);
        }
    }

    /** Words that differ in one byte anywhere must never take each other's IDs. */
    @Test void everyByteOfAWordCounts() {
        var encodings = encodings();
        for (int length = 1; length <= 40; length++) {
            var text = new StringBuilder();
            for (int i = 0; i < length; i++) {
                for (char c : "etao".toCharArray()) {
                    var word = new StringBuilder("etaoinshrdlu".repeat(4).substring(0, length));
                    word.setCharAt(i, c);
                    text.append(word).append('\n');
                }
            }
            check(encodings, text.toString(), PLAIN);
        }
    }

    /** More pieces than may wait, with equal ones before and after the queue empties, in tables that keep few of them. */
    @Test void waitingPiecesKeepTheirPlaces() {
        var encodings = encodings();
        var random = new Random(31);
        String letters = "etaoinshrdlu";
        for (int round = 0; round < 60; round++) {
            var words = new String[round % 3 == 0 ? 40 : 900];
            for (int i = 0; i < words.length; i++) {
                // Short words, some with more IDs than an entry holds, then words of up to 61 bytes, then longer ones.
                int kind = random.nextInt(20), length = 1 + random.nextInt(kind < 14 ? 15 : kind < 18 ? 61 : 130);
                var word = new StringBuilder(" ");
                for (int k = 1; k < length; k++) {
                    word.append(kind % 4 == 3 ? "qzxjk".charAt(random.nextInt(5)) : letters.charAt(random.nextInt(letters.length())));
                }
                words[i] = word.toString();
            }
            var text = new StringBuilder();
            for (int i = 0; i < 1_500; i++) {
                text.append(words[i < words.length ? i : random.nextInt(words.length)]);
                if (i % 400 == 399) text.append("<|eot_id|>");
            }
            check(encodings, text.toString(), round % 2 == 0 ? CONTROLS : PLAIN);
        }
    }

    /** One ID for each byte, where usual text has one for every four or five. */
    @Test void outputGrowsWhenEveryByteIsAnId() {
        var encodings = encodings();
        for (String unit : new String[]{"=", "= ", "=\n", "=a~b", "中=", "é", "🚀", "q=z=", "x".repeat(70) + "="}) {
            for (int n : new int[]{1, 60, 64, 300, 5_000}) check(encodings, unit.repeat(n), CONTROLS);
        }
    }

    @Test void anEncoderWorksAgainAfterAnErrorInsideACall() throws Exception {
        String text = "some words that merge and sesameopensesameopen, some words that merge";
        for (String broken : new String[]{"spans", "pool", "parts"}) {
            var encoder = packed(PackedEncoder.vectorModule(), PackedEncoder.MOST_RECENT_BITS, tokenizer.newWordTable(1));
            if (broken.equals("parts")) tokenizer.encode(encoder, "warm up the lanes sesame", PLAIN);
            var field = PackedEncoder.class.getDeclaredField(broken);
            field.setAccessible(true);
            field.set(encoder, null);
            assertThrows(NullPointerException.class, () -> tokenizer.encode(encoder, text, PLAIN));
            for (int i = 0; i < 2; i++) {
                assertArrayEquals(tokenizer.encodeReference(text, PLAIN), tokenizer.encode(encoder, text, PLAIN));
            }
        }
    }

    @Test void manyControlsStayFast() {
        String text = "<|eot_id|>a".repeat(200_000);
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(10),
                () -> assertEquals(400_001, tokenizer.encode(text, CONTROLS).length));
    }

    @Test void malformedTextIsReportedAtItsPlace() {
        for (String text : new String[]{"🚀\ud800", "a\udc00b", "\ud83d", "?\ud83d?", "é\udc00",
                "a".repeat(70) + "\ud83d", "🚀<|eot_id|>é\ud83d<|eot_id|>"}) {
            var expected = failure(() -> tokenizer.encodeReference(text, CONTROLS));
            for (Encoding encoding : encodings()) {
                var actual = failure(() -> encoding.encode(text, CONTROLS));
                assertEquals(expected.code(), actual.code());
                assertEquals(expected.unit(), actual.unit());
                assertEquals(expected.position(), actual.position());
                assertArrayEquals(tokenizer.encodeReference("after failure", PLAIN), encoding.encode("after failure", PLAIN));
            }
        }
        var encoder = tokenizer.newEncoder();
        assertEquals(TokenizerFailure.Code.INCOMPATIBLE_OPTIONS, failure(() -> encoder.encode("a", null)).code());
        assertEquals(TokenizerFailure.Code.MALFORMED_INPUT, failure(() -> encoder.encode(null, PLAIN)).code());
    }

    private static TokenizerFailure failure(Runnable call) {
        return assertInstanceOf(TokenizerFailure.class, assertThrows(RuntimeException.class, call::run));
    }

    private interface Utf8Encoding { int[] encode(byte[] input, int offset, int length, EncodeOptions options); }

    /** Every way to encode UTF-8 bytes, on both paths, and the decoding fallback. */
    private static List<Utf8Encoding> utf8Encodings() {
        var all = new ArrayList<Utf8Encoding>(List.of(tokenizer::encodeUtf8, tokenizer.newEncoder()::encodeUtf8,
                tokenizer.newEncoder(tokenizer.newWordTable(8))::encodeUtf8,
                (input, offset, length, options) -> tokenizer.encodeUtf8(null, input, offset, length, options)));
        for (boolean vector : PackedEncoder.vectorModule() ? new boolean[]{true, false} : new boolean[]{false}) {
            for (int bits : new int[]{4, PackedEncoder.MOST_RECENT_BITS}) {
                var encoder = packed(vector, bits, tokenizer.newWordTable(1));
                all.add((input, offset, length, options) -> tokenizer.encodeUtf8(encoder, input, offset, length, options));
            }
        }
        return all;
    }

    private static byte[] utf8(String text) { return text.getBytes(StandardCharsets.UTF_8); }

    /** Encode the bytes from inside a larger array of invalid bytes, and check that the caller's array is unchanged. */
    private static int[] encodeInside(Utf8Encoding encoding, byte[] bytes, int before, EncodeOptions options) {
        byte[] input = new byte[before + bytes.length + (before + bytes.length) % 4];
        Arrays.fill(input, (byte) 0xff);
        System.arraycopy(bytes, 0, input, before, bytes.length);
        byte[] copy = input.clone();
        int[] ids = encoding.encode(input, before, bytes.length, options);
        assertArrayEquals(copy, input, "the caller's bytes are unchanged");
        return ids;
    }

    /** The JDK's strict decoding: the text, or the index of the first malformed sequence. */
    private static Object decodeStrictly(byte[] bytes) {
        var in = ByteBuffer.wrap(bytes);
        var out = CharBuffer.allocate(bytes.length);
        var result = StandardCharsets.UTF_8.newDecoder().decode(in, out, true);
        return result.isError() ? (Object) in.position() : out.flip().toString();
    }

    /** Every UTF-8 encoding returns the reference IDs of the decoded text, or refuses it where the JDK does. */
    private static boolean checkUtf8(List<Utf8Encoding> encodings, byte[] bytes, EncodeOptions options) {
        Object decoded = decodeStrictly(bytes);
        for (int e = 0; e < encodings.size(); e++) {
            final int i = e;
            var encoding = encodings.get(i);
            int before = (i + bytes.length) % 9;
            if (decoded instanceof String text) {
                int[] expected = tokenizer.encodeReference(text, options);
                int[] actual = encodeInside(encoding, bytes, before, options);
                if (!Arrays.equals(expected, actual)) {
                    fail("encoding " + i + " differs at " + Arrays.mismatch(expected, actual) + " in " + HexFormat.of().formatHex(bytes));
                }
            } else {
                var failure = failure(() -> encodeInside(encoding, bytes, before, options));
                assertEquals(TokenizerFailure.Code.MALFORMED_INPUT, failure.code());
                assertEquals(TokenizerFailure.Unit.UTF8_INDEX, failure.unit());
                assertEquals((long) (Integer) decoded, failure.position(), () -> "encoding " + i + " in " + HexFormat.of().formatHex(bytes));
                assertArrayEquals(tokenizer.encodeReference("after failure", PLAIN), encodeInside(encoding, utf8("after failure"), 0, PLAIN));
            }
        }
        return decoded instanceof String;
    }

    @Test void utf8MatchesTheReference() {
        var encodings = utf8Encodings();
        var random = new Random(20261219);
        String letters = "etaoinshrdlu";
        EncodeOptions[] options = {EncodeOptions.RAW, CONTROLS, PLAIN, new EncodeOptions(true, false), new EncodeOptions(false, true)};
        for (int i = 0; i < 6_000; i++) {
            int[] pool = POOLS[random.nextInt(POOLS.length)];
            var text = new StringBuilder();
            int length = random.nextInt(i % 50 == 0 ? 600 : 100);
            for (int j = 0; j < length; j++) {
                int kind = random.nextInt(40);
                if (kind == 0) text.append("x".repeat(random.nextInt(90)));
                else if (kind == 1) text.append(i % 2 == 0 ? "<|eot_id|>" : "<|eot_id");
                else if (kind == 2) text.append("<|begin_of_text|><|end_of_text|>");
                else if (kind < 12) {
                    text.append(' ');
                    for (int k = random.nextInt(40); k > 0; k--) text.append(letters.charAt(random.nextInt(letters.length())));
                } else text.appendCodePoint(pool[random.nextInt(pool.length)]);
            }
            assertTrue(checkUtf8(encodings, utf8(text.toString()), options[i % options.length]));
        }
    }

    /** Pieces of text and of broken UTF-8: bad leads, overlong forms, surrogates, too high, cut short. */
    private static final byte[][] VALID = {utf8("a"), utf8(" the"), utf8("x".repeat(37)), utf8("é"), utf8("中"), utf8("🚀"),
        utf8("<|eot_id|>"), utf8("<|eot_id"), utf8("\n\n"), utf8("a\u0000b")};
    private static final byte[][] BROKEN = hex("80", "bf", "c0af", "c1bf", "c2", "df", "e09fbf", "e0a0", "eda080", "ed9fbf",
        "efbf", "f08fbfbf", "f09080", "f4908080", "f48fbfbf", "f5", "ff", "e4b8");

    private static byte[][] hex(String... pieces) {
        return Arrays.stream(pieces).map(HexFormat.of()::parseHex).toArray(byte[][]::new);
    }

    @Test void malformedUtf8IsReportedAtItsPlace() {
        var encodings = utf8Encodings();
        var random = new Random(19);
        int accepted = 0, refused = 0;
        for (int i = 0; i < 20_000; i++) {
            var bytes = new java.io.ByteArrayOutputStream();
            for (int j = random.nextInt(i % 100 == 0 ? 120 : 8); j > 0; j--) {
                bytes.writeBytes(random.nextInt(10) < 8 ? VALID[random.nextInt(VALID.length)] : BROKEN[random.nextInt(BROKEN.length)]);
            }
            if (checkUtf8(encodings, bytes.toByteArray(), i % 2 == 0 ? CONTROLS : EncodeOptions.RAW)) accepted++;
            else refused++;
        }
        assertTrue(accepted > 5_000 && refused > 5_000, accepted + " accepted, " + refused + " refused");
    }

    /** Every place in and around the 8- and 32-byte blocks that skip ASCII. */
    @Test void utf8BlockEdgesMatchTheReference() {
        var encodings = utf8Encodings();
        byte[][] inserts = {utf8("é"), utf8("🚀"), utf8("<|eot_id|>"), hex("80")[0], hex("e4b8")[0], hex("eda080")[0]};
        for (int length = 0; length <= 72; length++) {
            for (int at = 0; at <= length; at++) {
                for (byte[] insert : inserts) {
                    var bytes = new java.io.ByteArrayOutputStream();
                    bytes.writeBytes(utf8("ab ".repeat(length).substring(0, at)));
                    bytes.writeBytes(insert);
                    bytes.writeBytes(utf8("cd ".repeat(length).substring(at, length)));
                    checkUtf8(encodings, bytes.toByteArray(), CONTROLS);
                }
            }
        }
    }

    @Test void utf8ArgumentsAreChecked() {
        byte[] text = utf8("hello");
        for (Utf8Encoding encoding : utf8Encodings()) {
            assertEquals(TokenizerFailure.Code.INCOMPATIBLE_OPTIONS, failure(() -> encoding.encode(text, 0, 5, null)).code());
            assertEquals(TokenizerFailure.Code.MALFORMED_INPUT, failure(() -> encoding.encode(null, 0, 0, PLAIN)).code());
            assertThrows(IndexOutOfBoundsException.class, () -> encoding.encode(text, 3, 3, PLAIN));
            assertThrows(IndexOutOfBoundsException.class, () -> encoding.encode(text, -1, 2, PLAIN));
            assertThrows(IndexOutOfBoundsException.class, () -> encoding.encode(text, 0, -1, PLAIN));
            assertArrayEquals(new int[0], encoding.encode(text, 5, 0, PLAIN));
            assertArrayEquals(new int[] {BOS}, encoding.encode(text, 2, 0, CONTROLS));
            assertArrayEquals(tokenizer.encodeReference("ell", PLAIN), encoding.encode(text, 1, 3, PLAIN));
        }
    }

    /** The review's fixture: a slice of a larger array, cut inside a character, then whole. */
    @Test void aSliceIsReadOnlyWithinItsBounds() {
        byte[] backing = HexFormat.of().parseHex("aabbc3a9f09f9880e282ac");
        for (Utf8Encoding encoding : utf8Encodings()) {
            var failure = failure(() -> encoding.encode(backing, 2, 8, CONTROLS));
            assertEquals(TokenizerFailure.Code.MALFORMED_INPUT, failure.code());
            assertEquals(TokenizerFailure.Unit.UTF8_INDEX, failure.unit());
            assertEquals(6, failure.position(), "the € is cut short at the slice's sixth byte");
            assertArrayEquals(tokenizer.encodeReference("é😀€", CONTROLS), encoding.encode(backing, 2, 9, CONTROLS));
        }
    }

    /** A control token cut by either edge of the slice is ordinary text. */
    @Test void controlsCutBySliceEdgesAreText() {
        byte[] backing = utf8("ab<|eot_id|>cd<|eot_id|>");
        for (Utf8Encoding encoding : utf8Encodings()) {
            for (int from = 0; from <= backing.length; from++) {
                for (int to = from; to <= backing.length; to++) {
                    String text = new String(backing, from, to - from, StandardCharsets.UTF_8);
                    for (var options : new EncodeOptions[] {CONTROLS, PLAIN}) {
                        assertArrayEquals(tokenizer.encodeReference(text, options), encoding.encode(backing, from, to - from, options), text);
                    }
                }
            }
        }
    }

    /** After a refused slice, a kept encoder gives what a fresh one gives, and earlier results stay as they were. */
    @Test void utf8FailureLeavesEncodersUsable() {
        byte[] good = utf8("the quick brown fox <|eot_id|> jumps é中🚀 ".repeat(50));
        byte[] bad = utf8("the quick brown fox ".repeat(200) + "<|eot_id|>sesame x");
        bad[bad.length - 1] = (byte) 0xc3;
        byte[] after = utf8("after the failure, ordinary text 1234 ");
        for (var kept : List.of(tokenizer.newEncoder(), tokenizer.newEncoder(tokenizer.newWordTable(8)))) {
            int[] first = kept.encodeUtf8(good, 0, good.length, CONTROLS), copy = first.clone();
            assertEquals(bad.length - 1, failure(() -> kept.encodeUtf8(bad, 0, bad.length, CONTROLS)).position());
            assertArrayEquals(tokenizer.newEncoder().encodeUtf8(after, 0, after.length, CONTROLS), kept.encodeUtf8(after, 0, after.length, CONTROLS));
            assertArrayEquals(tokenizer.newEncoder().encodeUtf8(good, 0, good.length, CONTROLS), kept.encodeUtf8(good, 0, good.length, CONTROLS));
            assertArrayEquals(copy, first, "an earlier result is the caller's");
        }
    }

    /** clear() zeroes what a refused slice left behind, including the arrays it then lets go. */
    @Test void clearZeroesWhatAFailureLeft() throws Exception {
        var encoder = packed(PackedEncoder.vectorModule(), PackedEncoder.MOST_RECENT_BITS, tokenizer.newWordTable(1));
        byte[] bad = utf8("sesame opensesameopensesame ".repeat(100) + "<|eot_id|>sesame x");
        bad[bad.length - 1] = (byte) 0xc3;
        failure(() -> tokenizer.encodeUtf8(encoder, bad, 0, bad.length, CONTROLS));
        var held = buffers(encoder);
        assertTrue(held.stream().anyMatch(EncoderTest::nonzero));
        encoder.clear();
        assertFalse(holdsText(encoder));
        assertFalse(held.stream().anyMatch(EncoderTest::nonzero), "the arrays let go were zeroed first");
    }

    /** Every array the encoder refers to, with the keys and IDs of long words. */
    private static List<Object> buffers(PackedEncoder encoder) throws Exception {
        var all = new ArrayList<Object>();
        for (var field : PackedEncoder.class.getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
            field.setAccessible(true);
            Object value = field.get(encoder);
            if (value instanceof Object[] nested) {
                for (Object x : nested) if (x != null) all.add(x);
            } else if (value != null && value.getClass().isArray()) all.add(value);
        }
        return all;
    }

    private static boolean nonzero(Object array) {
        return switch (array) {
            case long[] a -> Arrays.stream(a).anyMatch(x -> x != 0);
            case int[] a -> Arrays.stream(a).anyMatch(x -> x != 0);
            case byte[] a -> !Arrays.equals(a, new byte[a.length]);
            default -> false;
        };
    }

    @Test void manyControlsStayFastAsUtf8() {
        byte[] text = utf8("<|eot_id|>a".repeat(200_000));
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(10),
                () -> assertEquals(400_001, tokenizer.encodeUtf8(text, 0, text.length, CONTROLS).length));
    }

    @Test void clearLeavesNoTextBehind() throws Exception {
        String secret = "sesame opensesameopensesame";
        var encoder = packed(PackedEncoder.vectorModule(), PackedEncoder.MOST_RECENT_BITS, tokenizer.newWordTable(1));
        tokenizer.encode(encoder, secret.repeat(40), PLAIN);
        assertTrue(holdsText(encoder));
        encoder.clear();
        assertFalse(holdsText(encoder));
        assertArrayEquals(tokenizer.encodeReference(secret, PLAIN), tokenizer.encode(encoder, secret, PLAIN));
        encoder.clear();
        byte[] bytes = utf8(secret.repeat(40));
        tokenizer.encodeUtf8(encoder, bytes, 0, bytes.length, CONTROLS);
        assertTrue(holdsText(encoder));
        encoder.clear();
        assertFalse(holdsText(encoder));
    }

    /** True if any buffer or table of the encoder holds something other than zeros. */
    private static boolean holdsText(PackedEncoder encoder) throws Exception {
        for (var field : PackedEncoder.class.getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
            field.setAccessible(true);
            Object value = field.get(encoder);
            boolean empty = switch (value) {
                case long[] a -> Arrays.stream(a).allMatch(x -> x == 0);
                case int[] a -> Arrays.stream(a).allMatch(x -> x == 0);
                case byte[] a -> Arrays.equals(a, new byte[a.length]);
                case Object[] a -> Arrays.stream(a).allMatch(x -> x == null);
                case null, default -> true;
            };
            if (!empty) return true;
        }
        return false;
    }

    @Test void workersCanFillOneWordTableAtOnce() throws Exception {
        var random = new Random(7);
        String letters = "etaoinshrdlu";
        var texts = new String[300];
        for (int i = 0; i < texts.length; i++) {
            var text = new StringBuilder();
            for (int w = 0; w < 120; w++) {
                text.append(' ');
                for (int k = random.nextInt(w % 4 == 0 ? 31 : 12); k >= 0; k--) text.append(letters.charAt(random.nextInt(letters.length())));
            }
            texts[i] = text.toString();
        }
        int[][] expected = Arrays.stream(texts).map(t -> tokenizer.encodeReference(t, PLAIN)).toArray(int[][]::new);
        int workers = 8;
        try (var pool = Executors.newFixedThreadPool(workers)) {
            for (int round = 0; round < 30; round++) {
                var words = tokenizer.newWordTable(round % 2 == 0 ? 1 : 8);
                var go = new CountDownLatch(1);
                var jobs = new ArrayList<Callable<Void>>();
                for (int w = 0; w < workers; w++) {
                    jobs.add(() -> {
                        var encoder = tokenizer.newEncoder(words);
                        go.await();
                        for (int i = 0; i < texts.length; i++) {
                            assertArrayEquals(expected[i], encoder.encode(texts[i], PLAIN));
                        }
                        return null;
                    });
                }
                var results = jobs.stream().map(pool::submit).toList();
                go.countDown();
                for (var result : results) result.get();
            }
        }
    }

    @Test void wordTablesStayWithTheirTokenizerAndSize() {
        var words = tokenizer.newWordTable(40);
        assertTrue(words.bytes() <= 40L << 20 && words.bytes() > 20L << 20);
        var other = tokenizer(new String[0]);
        assertEquals(TokenizerFailure.Code.INCOMPATIBLE_OPTIONS, failure(() -> other.newEncoder(words)).code());
        assertThrows(IllegalArgumentException.class, () -> tokenizer.newWordTable(0));
    }

    @Test void definitionsOutsideThePackedLayoutUseTheReference() {
        String[] reversed = merges.clone();
        for (int i = 0; i < 2; i++) {
            String rule = reversed[i];
            reversed[i] = reversed[3 - i];
            reversed[3 - i] = rule;
        }
        var other = tokenizer(reversed);
        assertEquals(Tokenizer.EncoderPath.REFERENCE, other.encoderPath());
        String text = "these aren't the 12345 lines\n\n we sought";
        int[] expected = other.encodeReference(text, EncodeOptions.RAW);
        assertArrayEquals(expected, other.encode(text, EncodeOptions.RAW));
        var encoder = other.newEncoder(other.newWordTable(1));
        assertArrayEquals(expected, encoder.encode(text, EncodeOptions.RAW));
        encoder.clear();
    }

    private static Utf8Budget.Slice slice(String text) {
        byte[] bytes = ("!" + text + "!").getBytes(StandardCharsets.UTF_8);
        return new Utf8Budget.Slice(bytes, 1, bytes.length - 2);
    }

    @Test void utf8BudgetIncludesSuffixReserveAndOneBos() {
        var options = EncodeOptions.RAW;
        int exact = tokenizer.encode("é中🚀?", options).length;
        var plan = Utf8Budget.plan(tokenizer, slice("é"), List.of(slice("X".repeat(100)), slice("中🚀")),
                slice("?"), exact + 7, 7, options);
        assertEquals(List.of(1), plan.selected());
        assertEquals(exact, plan.inputTokens());
        assertEquals(0, plan.remaining());
        assertEquals(tokenizer.definitionId(), plan.definitionId());
        assertThrows(IllegalArgumentException.class, () ->
                Utf8Budget.plan(tokenizer, slice("é"), List.of(), slice("?"), 7, 7, options));
    }

    @Test void budgetAccountsForMergesAcrossSlices() {
        assertEquals(1, tokenizer.encode("at", PLAIN).length);
        var plan = Utf8Budget.plan(tokenizer, slice("a"), List.of(slice("t")), slice(""), 1, 0, PLAIN);
        assertEquals(List.of(0), plan.selected());
        assertEquals(List.of(0), plan.deltas());
        assertEquals(1, plan.baseTokens());
    }

    @Test void budgetRejectsSplitScalarsAndUnsafeOptions() {
        byte[] bytes = "xé".getBytes(StandardCharsets.UTF_8);
        var bad = assertThrows(IllegalArgumentException.class, () -> Utf8Budget.plan(tokenizer,
                new Utf8Budget.Slice(bytes, 1, 1), List.of(), new Utf8Budget.Slice(bytes, 2, 1), 10, 0, PLAIN));
        var failure = assertInstanceOf(TokenizerFailure.class, bad);
        assertEquals(TokenizerFailure.Unit.UTF8_INDEX, failure.unit());
        assertEquals(0, failure.position());
        for (var options : List.of(CONTROLS, new EncodeOptions(false, false, true)))
            assertThrows(IllegalArgumentException.class, () ->
                    Utf8Budget.plan(tokenizer, slice(""), List.of(), slice(""), 10, 0, options));
    }

    @Test void countDirectUtf8() {
        CountTest.checkCounts(tokenizer);
    }

    @Test void incrementalDirectUtf8() {
        PlanningTest.checkSplits(tokenizer);
    }
}
