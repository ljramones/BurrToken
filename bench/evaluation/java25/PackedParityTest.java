import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;

import org.dynamisengine.burr.EncodeOptions;
import org.dynamisengine.burr.PackedEncoder;
import org.dynamisengine.burr.Tokenizer;
import org.dynamisengine.burr.TokenizerFailure;
import org.dynamisengine.burr.conformance.ConformanceSuite;

/**
 * Untimed check of {@link PackedEncoder} against the reference encoder.
 *
 * <p>Usage: PackedParityTest DEFINITION_DIRECTORY DEFINITION_ID VECTOR|SCALAR. Cases run twice, so the second pass
 * reads the tables of recent pieces that the first pass filled. Text aims at what this design can get wrong: the edges
 * of the 64-byte window, line breaks after symbols, contractions, digit groups and the change between ASCII and wider
 * characters.
 */
public record PackedParityTest(PackedEncoder encoder) implements ConformanceSuite.Subject {
    private static final int[][] POOLS = {
        "abcABC 're0123456789\t\r\n!?é中🚀\u0301\u00a0\u0085\u2028\u3000٣Ⅷ½".codePoints().toArray(),
        " \n\r\t\u00a0\u000b\f".codePoints().toArray(),
        "aé中 '''.sStTmMdDrReEvVlLſK".codePoints().toArray(),
        "!!.\n\n\r  a1".codePoints().toArray(),
        "?é🚀? a".codePoints().toArray(),
    };

    public static void main(String[] args) throws Exception {
        var definition = ScalarParity.readDefinition(Path.of(args[0]));
        boolean vector = args[2].equals("VECTOR");
        for (boolean remember : new boolean[]{true, false}) {
            var encoder = new PackedEncoder(definition, args[1], remember, vector);
            if (encoder.vectorized() != vector) throw new AssertionError("Unexpected path");
            var test = new PackedParityTest(encoder);
            for (int pass = 0; pass < 2; pass++) {
                var result = ConformanceSuite.verify(test);
                test.windows();
                test.characters();
                test.random(80_000, 20261217 + pass);
                test.malformed();
                System.out.println("remember=" + remember + " pass=" + pass + " " + result);
            }
            System.out.println(args[2] + " merged=" + encoder.mergedPieces() + " worker bytes="
                    + encoder.retainedBytes() + " shared bytes=" + encoder.sharedBytes());
        }
    }

    private void windows() {
        String[] tails = {
            "'re  12345\t\r\n   !?\nZ", "'s's'LL'ſx", "!!\n\n \n x", " \n \t\n  y", "1234567 89", "é中 🚀\u0301",
        };
        for (int n = 0; n <= 130; n++) {
            for (String fill : new String[]{"a", " ", "\n", "!", "7", "ab ", "- "}) {
                String prefix = fill.repeat(n).substring(0, n);
                for (String tail : tails) compare(prefix + tail + prefix);
            }
        }
        compare("");
        compare("abab".repeat(2048));
        compare("=".repeat(5000) + "\n".repeat(300) + " ".repeat(300));
    }

    private void characters() {
        for (int cp = 0; cp < 0x110000; cp++) {
            if (cp == 0xd800) cp = 0xe000;
            if (cp > 0x3000 && cp % (cp < 0x10000 ? 37 : 211) != 0) continue;
            String c = Character.toString(cp);
            compare("a" + c + "b" + c + c + " " + c + "1" + c + "\n" + c + " x'" + c);
        }
    }

    private void random(int rounds, long seed) {
        var random = new Random(seed);
        for (int i = 0; i < rounds; i++) {
            int[] pool = POOLS[random.nextInt(POOLS.length)];
            var text = new StringBuilder();
            int length = random.nextInt(i % 50 == 0 ? 600 : 100);
            for (int j = 0; j < length; j++) {
                int kind = random.nextInt(60);
                if (kind == 0) text.append("x".repeat(random.nextInt(90)));
                else if (kind == 1) text.append("-".repeat(random.nextInt(120)));
                else if (kind == 2) text.append(Integer.toString(random.nextInt(), 36));
                else text.appendCodePoint(pool[random.nextInt(pool.length)]);
            }
            compare(text.toString());
        }
    }

    private void malformed() {
        String[] texts = {"🚀\ud800", "a\udc00b", "\ud83d", "?\ud83d?", "é\udc00", "a".repeat(70) + "\ud83d"};
        for (String text : texts) {
            var expected = failure(() -> reference().encode(text, new EncodeOptions(true, false)));
            var actual = failure(() -> encode(text, true, false));
            if (expected.code() != actual.code() || expected.position() != actual.position()) {
                throw new AssertionError(expected + " but " + actual);
            }
            compare("after failure");
        }
    }

    private static TokenizerFailure failure(Runnable call) {
        try {
            call.run();
        } catch (IllegalArgumentException failure) {
            return (TokenizerFailure) failure;
        }
        throw new AssertionError("Unpaired surrogate accepted");
    }

    private void compare(String text) {
        int[] expected = reference().encode(text, new EncodeOptions(true, false)), actual = encode(text, true, false);
        int mismatch = Arrays.mismatch(expected, actual);
        if (mismatch >= 0) throw new AssertionError("First differing ID at " + mismatch + " in " + text);
        // A caller may change its result without changing a later one.
        Arrays.fill(actual, -1);
        if (!Arrays.equals(expected, encode(text, true, false))) throw new AssertionError("Output aliasing");
    }

    private Tokenizer reference() { return encoder.reference(); }
    public int[] encode(String text, boolean bos, boolean special) {
        return encoder.encode(text, new EncodeOptions(bos, special));
    }
    public String decode(int[] ids, boolean render) { return reference().decode(ids, render); }
    public byte[] tokenBytes(int id, boolean render) { return reference().tokenBytes(id, render); }
    public int vocabularySize() { return reference().vocabularySize(); }
    public boolean isEndOfGeneration(int id) { return reference().isEndOfGeneration(id); }
}
