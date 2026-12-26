package org.dynamisengine.burr;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * One reading of one library build in a fresh process. The clock runs from a Java string to IDs that the caller owns.
 * Usage: LibScreen KIT DEFINITION_ID default|keep DEPTH-new|DEPTH-repeat PASSES
 */
public class FirstPass {
    static String[] documents(Path dir, String name) throws Exception {
        var all = new ArrayList<String>();
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(dir.resolve("unseen/" + name + ".docs"))))) {
            while (in.available() > 0) all.add(new String(in.readNBytes(in.readInt()), UTF_8));
        }
        return all.toArray(String[]::new);
    }

    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]);
        var tokenizer = Tokenizer.prepare(Qualify.definition(dir), args[1]);
        var kept = args[2].equals("keep") ? tokenizer.newEncoder() : null;
        String depth = args[3].split("-")[0];
        boolean small = depth.equals("4096"), fresh = args[3].endsWith("new");
        int passes = Integer.parseInt(args[4]); int rounds = Integer.getInteger("rounds", 16);
        String[] warm, scored;
        if (fresh) {
            warm = documents(dir, depth + "-warm");
            scored = documents(dir, depth + "-scored");
        } else {
            warm = new String[] {Files.readString(dir.resolve("prompts/" + (small ? "short" : "extra") + "-prefix.txt"))};
            scored = new String[small ? 512 : 64];
            Arrays.fill(scored, warm[0]);
        }
        // The same warm-up as tonight's kit: 16 batches of 512 or 64 requests.
        for (int i = 0, n = rounds * (small ? 512 : 64); i < n; i++) {
            // A remembering encoder soon knows every warm-up word, and the code for new words would never be compiled.
            // Forget them at the start of each pass, except during the last quarter.
            if (fresh && kept != null && i % warm.length == 0 && i < n * 3 / 4) kept.clear();
            call(tokenizer, kept, warm[i % warm.length]);
        }
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long[] each = new long[passes * scored.length];
        int[][] results = new int[scored.length][];
        long bytes = bean.getCurrentThreadAllocatedBytes();
        for (int p = 0, k = 0; p < passes; p++) {
            for (int i = 0; i < scored.length; i++) {
                long start = System.nanoTime();
                results[i] = call(tokenizer, kept, scored[i]);
                each[k++] = System.nanoTime() - start;
            }
        }
        bytes = bean.getCurrentThreadAllocatedBytes() - bytes;
        for (int p = 0; p < passes; p++) { var b = new StringBuilder("pass " + (p + 1) + ":"); for (int i = 0; i < scored.length; i += scored.length / 6) { double x = 0; for (int k = 0; k < scored.length / 6; k++) x += each[p * scored.length + i + k]; b.append(String.format(" %.0f", x / (scored.length / 6) / 1000)); } System.out.println(b); }
        var digest = MessageDigest.getInstance("SHA-256");
        for (int[] ids : results) digest.update(Arrays.toString(ids).getBytes(UTF_8));
        double mean = Arrays.stream(each).average().orElseThrow() / 1000;
        Arrays.sort(each);
        System.out.printf(Locale.ROOT, "{\"path\":\"%s\",\"mean\":%.4f,\"p50\":%.4f,\"p95\":%.4f,\"bytes\":%d,\"ids\":\"%s\"}%n", tokenizer.encoderPath(), mean,
                each[each.length / 2] / 1e3, each[each.length * 95 / 100] / 1e3, bytes / each.length, java.util.HexFormat.of().formatHex(digest.digest()));
    }

    private static int[] call(Tokenizer tokenizer, TokenEncoder kept, String text) {
        return kept == null ? tokenizer.encode(text, EncodeOptions.RAW) : kept.encode(text, EncodeOptions.RAW);
    }
}
