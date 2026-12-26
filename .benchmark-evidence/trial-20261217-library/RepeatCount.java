package org.dynamisengine.burr;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Untimed count for X11. How much long-piece merging repeats inside one request, and how much of it a small table would
 * catch. It walks the reference rules, so the library needs no counters. Usage: RepeatCount KIT DEFINITION_ID DOCS...
 */
public class RepeatCount {
    private static final String[] SIZES = {"16-31", "32-62", "63+"};
    private static final int[] SLOTS = {256, 1024};

    public static void main(String[] args) throws Exception {
        var tokenizer = Tokenizer.prepare(Qualify.definition(Path.of(args[0])), args[1]);
        var pieceEnd = Tokenizer.class.getDeclaredMethod("pieceEnd", int[].class, int[].class, int.class);
        var encodePiece = Tokenizer.class.getDeclaredMethod("encodePiece", byte[].class, ArrayList.class);
        pieceEnd.setAccessible(true);
        encodePiece.setAccessible(true);
        for (int f = 2; f < args.length; f++) {
            long requests = 0, helped = 0, shortSteps = 0;
            long[] calls = new long[3], steps = new long[3], againCalls = new long[3], againSteps = new long[3];
            long[] caughtSteps = new long[SLOTS.length];
            try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(Path.of(args[f]))))) {
                while (in.available() > 0) {
                    String text = new String(in.readNBytes(in.readInt()), UTF_8);
                    requests++;
                    int[] points = text.codePoints().toArray(), kinds = new int[points.length];
                    for (int i = 0; i < points.length; i++) kinds[i] = Llama3CharacterClasses.of(points[i]);
                    var seen = new HashSet<String>();
                    var tables = new String[SLOTS.length][];
                    for (int t = 0; t < SLOTS.length; t++) tables[t] = new String[SLOTS[t]];
                    boolean any = false;
                    for (int i = 0, end; i < points.length; i = end) {
                        end = (int) pieceEnd.invoke(null, points, kinds, i);
                        String piece = new String(points, i, end - i);
                        byte[] bytes = piece.getBytes(UTF_8);
                        boolean first = seen.add(piece);
                        // The library already remembers short pieces inside a request.
                        if (bytes.length < 16 && !first) continue;
                        var ids = new ArrayList<Integer>();
                        encodePiece.invoke(tokenizer, bytes, ids);
                        if (ids.size() == 1) continue;
                        int work = bytes.length - ids.size();
                        if (bytes.length < 16) {
                            shortSteps += work;
                            continue;
                        }
                        int size = bytes.length < 32 ? 0 : bytes.length < 63 ? 1 : 2;
                        calls[size]++;
                        steps[size] += work;
                        if (!first) {
                            againCalls[size]++;
                            againSteps[size] += work;
                            any = true;
                        }
                        for (int t = 0; t < SLOTS.length; t++) {
                            int slot = (int) (piece.hashCode() * 0x9e3779b97f4a7c15L >>> 64 - Integer.numberOfTrailingZeros(SLOTS[t]));
                            if (piece.equals(tables[t][slot])) caughtSteps[t] += work;
                            else tables[t][slot] = piece;
                        }
                    }
                    if (any) helped++;
                }
            }
            long all = shortSteps + steps[0] + steps[1] + steps[2], again = againSteps[0] + againSteps[1] + againSteps[2];
            System.out.printf("%s: %d requests, %.0f merge steps each, %.0f%% from long pieces%n", Path.of(args[f]).getFileName(),
                    requests, all / (double) requests, 100.0 * (all - shortSteps) / all);
            for (int s = 0; s < 3; s++) {
                System.out.printf("  %-5s bytes: %.1f merges per request, %.0f%% repeat an earlier one, %.0f%% of their steps%n", SIZES[s],
                        calls[s] / (double) requests, 100.0 * againCalls[s] / Math.max(1, calls[s]), 100.0 * againSteps[s] / Math.max(1, steps[s]));
            }
            System.out.printf("  avoidable: %.1f%% of all merge steps, in %d of %d requests. A table of %d slots catches %.1f%%, %d slots %.1f%%%n",
                    100.0 * again / all, helped, requests, SLOTS[0], 100.0 * caughtSteps[0] / all, SLOTS[1], 100.0 * caughtSteps[1] / all);
        }
    }
}
