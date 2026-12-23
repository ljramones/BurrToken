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
        var chunker = t.chunker(14, 3, TokenChunker.Boundary.PARAGRAPH, options);
        var encoder = t.newEncoder();
        int checked = 0;
        try {
            for (int i = 0; i < n; i += 10) {
                String source = String.join("\n\n", texts.subList(i, Math.min(i + 10, n)));
                int previous = 0;
                for (var c : chunker.split(source)) {
                    var text = source.substring(c.utf16Start(), c.utf16End());
                    int len = encoder.encode(text, options).length;
                    if (c.utf16Start() > previous || c.utf16End() <= previous || len != c.tokens()
                            || len > 14 || c.overlapTokens() > 3
                            || encoder.count(source.substring(c.utf16Start(), previous), options) != c.overlapTokens())
                        throw new AssertionError("chunk checks");
                    previous = c.utf16End();
                }
                if (previous != source.length()) throw new AssertionError("chunk coverage");
                checked++;
            }
        } finally {
            encoder.clear();
        }
        var source = new ContextAssembler.Source("demo", "A café. A crossing. 東京");
        var evidence = java.util.List.of(new ContextAssembler.Evidence(
                                new EvidencePlanner.Group("a", 1, true, java.util.List.of()), source, 0, 12),
                        new ContextAssembler.Evidence(
                                new EvidencePlanner.Group("b", 3, false, java.util.List.of("a")), source, 8,
                                source.text().length()));
        var budget = new Prompt.Budget(256, 32);
        var result = ContextAssembler.assemble(t, budget, "Use evidence.", "Where?", evidence,
                false, EvidencePlanner.Strategy.EXACT);
        try (var session = new ContextSession(t, "Use evidence.", false, EvidencePlanner.Strategy.EXACT)) {
            session.update(budget, "Where?", evidence.subList(0, 1));
            var update = session.update(budget, "Where?", evidence);
            if (update.reusedCounts() == 0 || !update.result().text().equals(result.text())
                    || !update.result().plan().report().equals(result.plan().report()))
                throw new AssertionError("incremental context");
        }
        if (!result.text().equals("Use evidence.\n\n[a][b] " + source.text() + "\n\nWhere?")
                || result.citations().size() != 2 || result.plan().report().remaining() < 0)
            throw new AssertionError("context");
        var model = new ModelCatalog.Model("fixture", "local");
        var catalog = new ModelCatalog(java.util.List.of(new ModelCatalog.Binding(model, t.definitionId(),
                "replay", java.util.List.of())));
        var targets = java.util.List.of(new ModelComparison.Target(model, t, budget, false));
        var report = ModelComparison.compare(catalog, result.text(), targets);
        byte[] raw = result.text().getBytes(UTF_8);
        if (!report.equals(ModelComparison.compareUtf8(catalog, raw, 0, raw.length, targets))
                || report.rows().getFirst().tokens().orElseThrow() != result.plan().report().total())
            throw new AssertionError("model comparison");
        boolean lossless;
        try {
            TokenAlignment.of(t, result.text(), new EncodeOptions(false, false));
            lossless = true;
        } catch (IllegalStateException unsupported) {
            lossless = false;
        }
        if (lossless) {
            var trace = TokenAttribution.of(t, result);
            if (!Arrays.equals(trace.tokens().stream().mapToInt(TokenAttribution.Token::id).toArray(),
                    t.encode(result.text(), new EncodeOptions(false, false)))) throw new AssertionError("attribution");
        } else {
            try {
                TokenAttribution.of(t, result);
                throw new AssertionError("expected refusal of lossy attribution");
            } catch (IllegalStateException expectedRefusal) {
                // Exact offsets are unavailable for this input.
            }
        }
        System.out.println("losslessAttribution=" + lossless);
        System.out.println(t.definitionId() + " inputs=" + n + " chunkCases=" + checked);
    }
}
