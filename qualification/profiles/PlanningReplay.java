package org.dynamisengine.burrtoken;

import java.nio.file.Path;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Development replay on trusted local GGUF vocabularies, without model inference. */
public final class PlanningReplay {
    public static void main(String[] args) throws Exception {
        var targets = new ArrayList<ModelComparison.Target>();
        for (String file : args) {
            var kv = ProfileCheck.gguf(Path.of(file));
            var flags = new TreeMap<String, Boolean>();
            for (String key : List.of("add_bos_token", "add_eos_token", "clean_spaces"))
                if (kv.get("ggml." + key) instanceof Long v) flags.put(key, v != 0);
            String pre = (String) kv.get("ggml.pre");
            var def = new TokenizerDefinition((String) kv.get("ggml.model"), pre, flags,
                    (String[]) kv.get("ggml.tokens"),
                    Arrays.stream((long[]) kv.get("ggml.token_type")).mapToInt(Math::toIntExact).toArray(),
                    (String[]) kv.get("ggml.merges"), Math.toIntExact((long) kv.get("ggml.bos_token_id")),
                    Math.toIntExact((long) kv.get("ggml.eos_token_id")));
            var model = switch (pre) {
                case "llama-bpe" -> new ModelCatalog.Model("Llama-3.2-1B-Instruct", "Q4_K_M");
                case "qwen2" -> new ModelCatalog.Model("Qwen3-0.6B", "Q8_0");
                case "gpt-4o" -> new ModelCatalog.Model("gpt-oss-20b", "MXFP4");
                default -> throw new IllegalArgumentException("Unexpected fixture");
            };
            var manual = ModelCatalog.referenceModels().resolve(model, () -> def).requireMatch();
            var t = GgufTokenizer.load(Path.of(file), manual.definitionId());
            targets.add(new ModelComparison.Target(model, t, new Prompt.Budget(96, 32), false));
            int cases = 0;
            for (String text : List.of("", " the", "🌊é東京", "A\r\nB", "<|endoftext|>", "<|eot_id|>",
                    "<|channel|>", "<|im_start|>", "1234567890", "abc".repeat(1500))) {
                byte[] bytes = text.getBytes(UTF_8);
                for (boolean special : List.of(false, true)) {
                    var options = new EncodeOptions(false, special);
                    int[] expected = t.encode(text, options);
                    if (t.count(text, options) != expected.length ||
                            t.countUtf8(bytes, 0, bytes.length, options) != expected.length)
                        throw new AssertionError("count");
                    var spans = TokenAlignment.ofUtf8(t, bytes, 0, bytes.length, options);
                    if (!Arrays.equals(expected, spans.stream().mapToInt(TokenAlignment.Span::id).toArray()))
                        throw new AssertionError("alignment");
                    try (var session = new TokenSession(t, options)) {
                        int split = bytes.length / 2;
                        session.feed(bytes, 0, split, false);
                        session.feed(bytes, split, bytes.length - split, true);
                        if (!Arrays.equals(expected, session.ids())) throw new AssertionError("incremental");
                    }
                    if (!special) {
                        var prompt = new Prompt(Optional.empty(), false, List.of(Prompt.Part.text("body", text)));
                        if (prompt.account(t, new Prompt.Budget(expected.length, 0)).remaining() != 0)
                            throw new AssertionError("accounting");
                    }
                    cases++;
                }
            }
            var documents = List.of("A quiet crossing.", "", "🌊é東京", "<|eot_id|>", "a".repeat(4097),
                    "12", "34", "<|im_start|>", "<|channel|>", "the ".repeat(100));
            var bytes = documents.stream().map(s -> s.getBytes(UTF_8)).toList();
            for (boolean parse : List.of(false, true)) {
                var flagsForBatch = new EncodeOptions(false, parse);
                var batch = t.batch(3);
                var ids = batch.encode(documents, flagsForBatch);
                var raw = batch.encodeUtf8(bytes, flagsForBatch);
                var counts = batch.count(documents, flagsForBatch);
                var rawCounts = batch.countUtf8(bytes, flagsForBatch);
                var stream = batch.stream(4, 8192);
                long delivered = stream.encode(documents, flagsForBatch, (first, window) -> {
                    for (int i = 0; i < window.length; i++)
                        if (!Arrays.equals(window[i], ids[(int) first + i])) throw new AssertionError("stream IDs");
                    return true;
                });
                long counted = stream.countUtf8(bytes, flagsForBatch, (first, window) -> {
                    for (int i = 0; i < window.length; i++)
                        if (window[i] != counts[(int) first + i]) throw new AssertionError("stream counts");
                    return true;
                });
                if (delivered != documents.size() || counted != documents.size())
                    throw new AssertionError("stream length");
                for (int i = 0; i < documents.size(); i++) {
                    int[] expected = t.encode(documents.get(i), flagsForBatch);
                    if (!Arrays.equals(ids[i], expected) || !Arrays.equals(raw[i], expected)
                            || counts[i] != expected.length || rawCounts[i] != expected.length)
                        throw new AssertionError("batch");
                }
            }
            int chunkCases = 0;
            String passage = "First crossing. Next stop!\r\n\r\nA quiet hill. 世界 é 🌊 <|eot_id|> ".repeat(6);
            byte[] framed = ("!" + passage + "?").getBytes(UTF_8);
            var encoder = t.newEncoder();
            try {
                for (var mode : TokenChunker.Boundary.values()) {
                    for (boolean parse : List.of(false, true)) {
                        var options = new EncodeOptions(false, parse);
                        var chunks = t.chunker(18, 4, mode, options).splitUtf8(framed, 1, framed.length - 2);
                        int covered = 1;
                        for (var c : chunks) {
                            String source = passage.substring(c.utf16Start(), c.utf16End());
                            int[] direct = encoder.encode(source, options);
                            if (c.byteStart() > covered || c.byteEnd() <= covered || direct.length > 18
                                    || direct.length != c.tokens() || c.overlapTokens() > 4
                                    || c.overlapTokens() != encoder.countUtf8(framed, c.byteStart(),
                                            covered - c.byteStart(), options)
                                    || !Arrays.equals(direct, encoder.encodeUtf8(framed, c.byteStart(),
                                            c.byteEnd() - c.byteStart(), options))) throw new AssertionError("chunk");
                            covered = c.byteEnd();
                        }
                        if (covered != framed.length - 1) throw new AssertionError("coverage");
                        chunkCases++;
                    }
                }
            } finally {
                encoder.clear();
            }
            var source = new ContextAssembler.Source("invented", passage);
            var contextOptions = new EncodeOptions(false, false);
            var ranges = t.chunker(40, 12, TokenChunker.Boundary.PARAGRAPH, contextOptions).split(passage);
            var evidence = new ArrayList<ContextAssembler.Evidence>();
            var separate = new StringBuilder("Use cited evidence.");
            for (int i = 0; i < Math.min(5, ranges.size()); i++) {
                var range = ranges.get(i);
                String label = "S" + i;
                evidence.add(source.chunk(new EvidencePlanner.Group(label, i + 1, i == 0, List.of()), range));
                separate.append("\n\n[").append(label).append("] ")
                        .append(passage, range.utf16Start(), range.utf16End());
            }
            var full = ContextAssembler.assemble(t, new Prompt.Budget(4096, 128), "Use cited evidence.",
                    "Where?", evidence, false, EvidencePlanner.Strategy.EXACT);
            var attribution = TokenAttribution.of(t, full);
            int exclusive = 0;
            for (var kind : TokenAttribution.Kind.values()) exclusive += Math.toIntExact(attribution.exclusive(kind));
            if (exclusive + attribution.shared() != attribution.total() || !Arrays.equals(
                    attribution.tokens().stream().mapToInt(TokenAttribution.Token::id).toArray(),
                    t.encode(full.text(), contextOptions))) throw new AssertionError("token attribution");
            System.out.println(pre + " attributionTotal=" + attribution.total() + " shared=" + attribution.shared());
            int before = t.count(separate.append("\n\nWhere?").toString(), contextOptions);
            int after = full.plan().report().total();
            if (full.citations().size() != evidence.size() || after >= before)
                throw new AssertionError("expected shared source text");
            for (var strategy : EvidencePlanner.Strategy.values()) {
                var result = ContextAssembler.assemble(t, new Prompt.Budget(after + 31, 32), "Use cited evidence.",
                        "Where?", evidence, false, strategy);
                if (result.plan().omitted().isEmpty() || !result.plan().selected().contains("S0")
                        || t.encode(result.text(), contextOptions).length > after - 1)
                    throw new AssertionError("reserved context");
                for (var c : result.citations())
                    if (!passage.substring(c.sourceStart(), c.sourceEnd())
                            .equals(result.text().substring(c.promptStart(), c.promptEnd())))
                        throw new AssertionError("citation fidelity");
            }
            try (var session = new ContextSession(t, "Use cited evidence.", false, EvidencePlanner.Strategy.EXACT)) {
                var budget = new Prompt.Budget(4096, 128);
                session.update(budget, "Where?", evidence);
                var changed = evidence.subList(0, evidence.size() - 1);
                var edited = session.update(budget, "Where?", changed);
                var fresh = ContextAssembler.assemble(t, budget, "Use cited evidence.", "Where?", changed,
                        false, EvidencePlanner.Strategy.EXACT);
                if (edited.reusedCounts() == 0 || !edited.result().text().equals(fresh.text())
                        || !edited.result().citations().equals(fresh.citations())
                        || !edited.result().plan().report().equals(fresh.plan().report()))
                    throw new AssertionError("context update");
            }
            System.out.println(pre + " separateTokens=" + before + " assembledTokens=" + after);
            int updates = 0;
            long reused = 0, total = 0;
            for (boolean parse : List.of(false, true)) {
                var options = new EncodeOptions(false, parse);
                try (var session = new TokenSession(t, options)) {
                    String text = "A quiet crossing. Next word ".repeat(40);
                    session.append(text);
                    if (session.prefixBytes() == 0) throw new AssertionError("checkpoint unavailable");
                    if (!Arrays.equals(session.ids(), t.encode(text, options))) throw new AssertionError("initial");
                    for (int i = 0; i < 12; i++) {
                        for (String part : List.of(" the", "re", " 🌊é東京", "\r\n", "<|im_", "start|>",
                                "<|eot_id|>", "<|channel|>", "123456", " more words ".repeat(25))) {
                            reused += session.prefixBytes();
                            text += part;
                            total += text.getBytes(UTF_8).length;
                            int[] expected = t.encode(text, options);
                            if (session.append(part) != expected.length || !Arrays.equals(expected, session.ids()))
                                throw new AssertionError("prefix reuse");
                            updates++;
                        }
                    }
                }
            }
            if (reused == 0 || reused >= total) throw new AssertionError("invalid prefix accounting");
            System.out.println(pre + " " + t.definitionId() + " cases=" + cases + " chunkCases=" + chunkCases + " updates=" + updates
                    + " retainedPrefixBytes=" + reused + " fullBytes=" + total);
        }
        String prompt = "Use the cited evidence.\n\n[F1] The ferry left at 12:45. 東京 → 横浜 🌊\n\n"
                + "[F2] At 13:10 the keeper wrote, “No return crossing today.”\n\nWhen did the ferry leave?";
        var catalog = ModelCatalog.referenceModels();
        var report = ModelComparison.compare(catalog, prompt, targets);
        var bytes = prompt.getBytes(UTF_8);
        if (!report.equals(ModelComparison.compareUtf8(catalog, bytes, 0, bytes.length, targets)))
            throw new AssertionError("comparison UTF-8");
        for (int i = 0; i < targets.size(); i++) {
            var target = targets.get(i);
            var row = report.rows().get(i);
            int expected = target.tokenizer().encode(prompt, new EncodeOptions(false, false)).length;
            if (row.tokens().orElseThrow() != expected || row.remaining().orElseThrow() != 64 - expected)
                throw new AssertionError("comparison count");
            System.out.println(row.model().name() + " comparisonTokens=" + expected + " " + row.status());
        }
    }
}
