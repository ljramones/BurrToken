import org.dynamisengine.burrtoken.EncodeOptions;
import org.dynamisengine.burrtoken.TokenEncoder;
import org.dynamisengine.burrtoken.Tokenizer;
import org.dynamisengine.burrtoken.conformance.ConformanceSuite;

/** Compare the 2.0 count entry points with the pinned 1.1.0 suite. */
record CountReplay(Tokenizer tokenizer, TokenEncoder encoder) implements ConformanceSuite.Utf8Subject {
    public static void main(String[] args) throws Exception {
        var definition = ScalarParity.readDefinition(java.nio.file.Path.of(args[0]));
        var t = Tokenizer.prepare(definition, args[1]);
        var subject = new CountReplay(t, t.newEncoder(t.newWordTable(1)));
        try {
            System.out.println(t.encoderPath() + " counts " + ConformanceSuite.verify(subject));
            System.out.println(t.encoderPath() + " byte counts " + ConformanceSuite.verifyUtf8(subject));
        } finally {
            subject.encoder.clear();
        }
    }

    public int[] encode(String text, boolean bos, boolean special) {
        var options = new EncodeOptions(bos, special);
        int[] ids = tokenizer.encode(text, options);
        if (ids.length != tokenizer.count(text, options) || ids.length != encoder.count(text, options))
            throw new AssertionError("String count mismatch");
        return ids;
    }

    public int[] encodeUtf8(byte[] input, int offset, int length, boolean bos, boolean special) {
        var options = new EncodeOptions(bos, special);
        int count = encoder.countUtf8(input, offset, length, options);
        int[] ids = tokenizer.encodeUtf8(input, offset, length, options);
        if (count != ids.length || count != tokenizer.countUtf8(input, offset, length, options))
            throw new AssertionError("Byte count mismatch");
        return ids;
    }

    public String failure(RuntimeException e) {
        return e instanceof org.dynamisengine.burrtoken.TokenizerFailure f
                ? f.code() + " " + f.unit() + " " + f.position() : null;
    }

    public String decode(int[] ids, boolean render) { return tokenizer.decode(ids, render); }
    public byte[] tokenBytes(int id, boolean render) { return tokenizer.tokenBytes(id, render); }
    public int vocabularySize() { return tokenizer.vocabularySize(); }
    public boolean isEndOfGeneration(int id) { return tokenizer.isEndOfGeneration(id); }
}
