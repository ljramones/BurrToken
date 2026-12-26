import org.dynamisengine.burrtoken.EncodeOptions;
import org.dynamisengine.burrtoken.Tokenizer;
import org.dynamisengine.burrtoken.conformance.ConformanceSuite;

/** Test adapter for the standalone library. EI supplies its own facade to this same suite. */
record BurrSubject(Tokenizer tokenizer, Bytes bytes) implements ConformanceSuite.Utf8Subject {
    interface Bytes { int[] encode(byte[] input, int offset, int length, EncodeOptions options); }

    public static void main(String[] args) throws Exception {
        var definition = ScalarParity.readDefinition(java.nio.file.Path.of(args[0]));
        var tokenizer = Tokenizer.prepare(definition, args[1]);
        var subject = new BurrSubject(tokenizer, tokenizer::encodeUtf8);
        try {
            Tokenizer.prepare(definition, org.dynamisengine.burrtoken.TokenizerDefinition.SCHEMA + ":" + "0".repeat(64));
            throw new AssertionError("Incompatible definition pin accepted");
        } catch (IllegalArgumentException mismatch) {
            if (!(mismatch instanceof org.dynamisengine.burrtoken.TokenizerFailure failure)
                    || failure.code() != org.dynamisengine.burrtoken.TokenizerFailure.Code.IDENTITY_MISMATCH) throw mismatch;
        }
        System.out.println("Packaged conformance replay: " + ConformanceSuite.verify(subject));
        System.out.println("Packaged UTF-8 replay, " + tokenizer.encoderPath() + ", Tokenizer: " + ConformanceSuite.verifyUtf8(subject));
        System.out.println("Packaged UTF-8 replay, " + tokenizer.encoderPath() + ", TokenEncoder: "
                + ConformanceSuite.verifyUtf8(new BurrSubject(tokenizer, tokenizer.newEncoder()::encodeUtf8)));
        System.out.println("Packaged UTF-8 replay, " + tokenizer.encoderPath() + ", shared WordTable: "
                + ConformanceSuite.verifyUtf8(new BurrSubject(tokenizer, tokenizer.newEncoder(tokenizer.newWordTable(40))::encodeUtf8)));
    }

    public int[] encodeUtf8(byte[] input, int offset, int length, boolean bos, boolean special) {
        return bytes.encode(input, offset, length, new EncodeOptions(bos, special));
    }
    public String failure(RuntimeException e) {
        return e instanceof org.dynamisengine.burrtoken.TokenizerFailure f ? f.code() + " " + f.unit() + " " + f.position() : null;
    }

    public int[] encode(String text, boolean bos, boolean special) {
        return tokenizer.encode(text, new EncodeOptions(bos, special));
    }
    public String decode(int[] ids, boolean render) { return tokenizer.decode(ids, render); }
    public byte[] tokenBytes(int id, boolean render) { return tokenizer.tokenBytes(id, render); }
    public int vocabularySize() { return tokenizer.vocabularySize(); }
    public boolean isEndOfGeneration(int id) { return tokenizer.isEndOfGeneration(id); }
}
