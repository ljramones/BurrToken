import org.dynamisengine.burrtoken.*;

/** Written and compiled against 1.0.0, then run unchanged against 1.1.0. */
public class OldConsumer {
    /** An exhaustive switch over the 1.0.0 units, with no default. */
    static String describe(TokenizerFailure f) {
        return switch (f.unit()) {
            case NONE -> "no place";
            case UTF16_INDEX -> "UTF-16 index " + f.position();
            case TOKEN_INDEX -> "token " + f.position();
            case MERGE_RANK -> "merge " + f.position();
        };
    }

    public static void main(String[] args) throws Exception {
        var t = Tokenizer.prepare(ScalarParity.readDefinition(java.nio.file.Path.of(args[0])), args[1]);
        var plain = new EncodeOptions(true, true);
        String text = "Hello <|eot_id|> é中🚀 world";
        int[] a = t.encode(text, plain), b = t.newEncoder().encode(text, plain), c = t.newEncoder(t.newWordTable(8)).encode(text, plain);
        if (!java.util.Arrays.equals(a, b) || !java.util.Arrays.equals(a, c)) throw new AssertionError("encoders differ");
        if (!t.decode(a, true).equals("<|begin_of_text|>" + text)) throw new AssertionError("decode");
        try { t.encode("ab\ud800", plain); throw new AssertionError("accepted"); }
        catch (IllegalArgumentException e) { System.out.println("old API failure: " + ((TokenizerFailure) e).code() + ", " + describe((TokenizerFailure) e)); }
        try { t.decode(new int[] {-1}, false); throw new AssertionError("accepted"); }
        catch (RuntimeException e) { System.out.println("old API failure: " + ((TokenizerFailure) e).code() + ", " + describe((TokenizerFailure) e)); }
        System.out.println("encode " + a.length + " ids, path " + t.encoderPath() + ", identity " + t.definitionId().substring(0, 30) + "…");
        // The risk: a byte failure from new code reaches this 1.0.0 switch.
        try {
            var m = Tokenizer.class.getMethod("encodeUtf8", byte[].class, int.class, int.class, EncodeOptions.class);
            m.invoke(t, new byte[] {'a', (byte) 0xc3}, 0, 2, plain);
        } catch (java.lang.reflect.InvocationTargetException e) {
            try { System.out.println("byte failure: " + describe((TokenizerFailure) e.getCause())); }
            catch (MatchException risk) { System.out.println("byte failure reaching the 1.0.0 switch: " + risk.getClass().getSimpleName()); }
        } catch (NoSuchMethodException none) { System.out.println("no encodeUtf8 in this jar"); }
    }
}
