package org.dynamisengine.burr.cabi;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.stream.Collectors;

import org.dynamisengine.burr.EncodeOptions;
import org.dynamisengine.burr.TokenEncoder;
import org.dynamisengine.burr.Tokenizer;

/**
 * The examples' output from the Java library on a JVM, for comparison with the native examples. It reads the GGUF
 * file with the same reader as libburrtoken and prints exactly what the examples print.
 */
public final class JavaReference {
    private static final String[] TEXTS = {
        "Hello, world!",
        "BurrToken turns text into token IDs: 日本語, emoji 🚀, and code like x += 1;",
        "<|start_header_id|>user<|end_header_id|>\n\nHi there<|eot_id|>",
    };

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            System.err.println("usage: JavaReference model.gguf");
            System.exit(2);
        }
        Tokenizer tokenizer = Tokenizer.prepare(GgufTokenizer.read(Path.of(args[0])));
        TokenEncoder encoder = tokenizer.newEncoder();
        System.out.println("definition " + tokenizer.definitionId());
        System.out.println("path " + tokenizer.encoderPath());
        System.out.println("vocabulary " + tokenizer.vocabularySize() + " bos " + tokenizer.bosTokenId()
                + " eos " + tokenizer.eosTokenId());
        var options = new EncodeOptions(true, true);
        boolean same = true;
        for (String text : TEXTS) {
            int[] ids = tokenizer.encode(text, options);
            same &= Arrays.equals(ids, encoder.encode(text, options));
            System.out.println("ids " + Arrays.stream(ids).mapToObj(String::valueOf).collect(Collectors.joining(" ")));
            System.out.println("text " + tokenizer.decode(ids, false));
        }
        System.out.println("remembering encoder gives the same IDs: " + (same ? "yes" : "no"));
    }
}
