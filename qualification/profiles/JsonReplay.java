package org.dynamisengine.burrtoken;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Replay invented inputs and reference IDs from check-json.py without model inference. */
public final class JsonReplay {
    public static void main(String[] args) throws Exception {
        var path = Path.of(args[0]);
        var t = args[2].equals("experimental") ? Tokenizer.loadExperimental(path) : Tokenizer.load(path);
        var options = new EncodeOptions(false, true);
        int n = 0;
        for (String row : Files.readAllLines(Path.of(args[1]))) {
            var parts = row.split(":", 2);
            byte[] bytes = Base64.getDecoder().decode(parts[0]);
            String text = new String(bytes, UTF_8);
            int[] ids = t.encode(text, options);
            if (!Arrays.toString(ids).equals(parts[1])
                    || !Arrays.equals(ids, t.encodeUtf8(bytes, 0, bytes.length, options))
                    || t.count(text, options) != ids.length
                    || t.countUtf8(bytes, 0, bytes.length, options) != ids.length)
                throw new AssertionError("Mismatch on row " + n);
            n++;
        }
        System.out.println(t.definitionId() + " inputs=" + n);
    }
}
