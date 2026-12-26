import java.nio.charset.StandardCharsets;
import org.dynamisengine.burrtoken.*;
import org.dynamisengine.burrtoken.conformance.ConformanceSuite;

/** Faulty byte subjects. The suite must refuse each one. */
public class NegativeSubjects {
    interface Bytes { int[] encode(Tokenizer t, byte[] in, int off, int len, EncodeOptions o); }
    record Faulty(Tokenizer tokenizer, Bytes bytes, boolean utf16) implements ConformanceSuite.Utf8Subject {
        public int[] encode(String text, boolean bos, boolean special) { return tokenizer.encode(text, new EncodeOptions(bos, special)); }
        public String decode(int[] ids, boolean render) { return tokenizer.decode(ids, render); }
        public byte[] tokenBytes(int id, boolean render) { return tokenizer.tokenBytes(id, render); }
        public int vocabularySize() { return tokenizer.vocabularySize(); }
        public boolean isEndOfGeneration(int id) { return tokenizer.isEndOfGeneration(id); }
        public int[] encodeUtf8(byte[] in, int off, int len, boolean bos, boolean special) { return bytes.encode(tokenizer, in, off, len, new EncodeOptions(bos, special)); }
        public String failure(RuntimeException e) {
            return e instanceof TokenizerFailure f ? f.code() + " " + (utf16 ? "UTF16_INDEX" : f.unit()) + " " + f.position() : null;
        }
    }
    public static void main(String[] args) throws Exception {
        var t = Tokenizer.prepare(ScalarParity.readDefinition(java.nio.file.Path.of(args[0])), args[1]);
        Bytes good = Tokenizer::encodeUtf8;
        Object[][] faults = {
            {"replaces malformed bytes", (Bytes) (k, in, off, len, o) -> k.encode(new String(in, off, len, StandardCharsets.UTF_8), o), false},
            {"reports String positions", good, true},
            {"ignores the offset", (Bytes) (k, in, off, len, o) -> k.encodeUtf8(in, 0, len, o), false},
            {"writes into the caller's array", (Bytes) (k, in, off, len, o) -> { int[] r = k.encodeUtf8(in, off, len, o); if (len > 0) in[off] ^= 1; return r; }, false},
            {"drops the BOS", (Bytes) (k, in, off, len, o) -> k.encodeUtf8(in, off, len, new EncodeOptions(false, o.parseSpecial())), false},
        };
        int caught = 0;
        for (Object[] f : faults) {
            try {
                ConformanceSuite.verifyUtf8(new Faulty(t, (Bytes) f[1], (Boolean) f[2]));
                System.out.println("NOT CAUGHT: " + f[0]);
            } catch (AssertionError | RuntimeException e) {
                caught++;
                System.out.println("caught: " + f[0] + " -> " + e.getMessage());
            }
        }
        System.out.println(caught + " of " + faults.length + " faulty subjects refused");
        System.out.println("control: " + ConformanceSuite.verifyUtf8(new Faulty(t, good, false)));
    }
}
