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
        var texts = new java.util.ArrayList<String>();
        var inputs = new java.util.ArrayList<byte[]>();
        var expected = new java.util.ArrayList<int[]>();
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
            texts.add(text);
            inputs.add(bytes);
            expected.add(ids);
            n++;
        }
        var batch = t.batch(2);
        int[][] rows = expected.toArray(int[][]::new);
        int[] counts = expected.stream().mapToInt(ids -> ids.length).toArray();
        if (!Arrays.deepEquals(rows, batch.encode(texts, options))
                || !Arrays.deepEquals(rows, batch.encodeUtf8(inputs, options))
                || !Arrays.equals(counts, batch.count(texts, options))
                || !Arrays.equals(counts, batch.countUtf8(inputs, options)))
            throw new AssertionError("Batch mismatch");
        var stream = batch.stream(127, 65536);
        long delivered = stream.count(texts, options, (first, window) -> {
            for (int i = 0; i < window.length; i++)
                if (window[i] != counts[Math.toIntExact(first + i)]) throw new AssertionError("Stream count");
            return true;
        });
        long encoded = stream.encodeUtf8(inputs, options, (first, window) -> {
            for (int i = 0; i < window.length; i++)
                if (!Arrays.equals(window[i], rows[Math.toIntExact(first + i)])) throw new AssertionError("Stream IDs");
            return true;
        });
        if (delivered != n || encoded != n) throw new AssertionError("Stream length");
        System.out.println(t.definitionId() + " inputs=" + n);
    }
}
