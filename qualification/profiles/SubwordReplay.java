package org.dynamisengine.burrtoken;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Native comparison for a known embedding vocabulary or the local T5-format test fixture. */
public final class SubwordReplay {
    public static void main(String[] args) throws Exception {
        var kv = ProfileCheck.gguf(Path.of(args[0]));
        var dir = Path.of(args[1]);
        String[] pieces = (String[]) kv.get("ggml.tokens");
        int[] types = Arrays.stream((long[]) kv.get("ggml.token_type")).mapToInt(Math::toIntExact).toArray();
        int bos = Math.toIntExact((long) kv.get("ggml.bos_token_id"));
        int eos = Math.toIntExact((long) kv.get("ggml.eos_token_id"));
        int unknown = Math.toIntExact((long) kv.get("ggml.unknown_token_id"));
        Tokenizer tokenizer;
        boolean bert = "bert".equals(kv.get("ggml.model"));
        if (bert) {
            int pad = Math.toIntExact((long) kv.get("ggml.padding_token_id"));
            var definition = TokenizerDefinition.experimentalWordPiece(pieces, types, bos, eos, unknown, pad);
            var catalog = ModelCatalog.experimentalEmbeddingModels();
            tokenizer = catalog.resolve(new ModelCatalog.Model("mxbai-embed-large", "bert-30522"),
                    () -> definition).requireMatch();
            catalog.resolve(new ModelCatalog.Model("nomic-embed-text", "bert-30522"), () -> definition).requireMatch();
        } else {
            if (!"t5".equals(kv.get("ggml.model")) || !Long.valueOf(1).equals(kv.get("ggml.add_space_prefix"))
                    || !Long.valueOf(1).equals(kv.get("ggml.remove_extra_whitespaces")))
                throw new IllegalArgumentException("Expected invented Unigram fixture");
            tokenizer = Tokenizer.prepare(TokenizerDefinition.experimentalUnigram(pieces, types,
                    (float[]) kv.get("ggml.scores"), bos, eos, unknown),
                    "burr.unigram.v1:c970a835660d7454b9442ec0f4ca2416bee1c0906dac0764cc6fddbd8e787959");
        }
        var loaded = bert ? GgufTokenizer.loadExperimental(Path.of(args[0]))
                : GgufTokenizer.loadExperimental(Path.of(args[0]), tokenizer.definitionId());
        if (!loaded.definitionId().equals(tokenizer.definitionId())) throw new AssertionError("GGUF identity");
        tokenizer = loaded;
        if (args.length == 3 && args[2].equals("generate")) {
            var random = new Random(7331);
            var parts = bert ? List.of("café", "ABC", "abc", "中", "👁", "[CLS]", "[SEP]", "[UNK]", " ",
                    "!", "unbelievably", "α", "ü", "é", "Ø", "\0", "\n", "[MASK]", "[PAD]", "하늘")
                    : List.of("a", "b", "c", "x", "aa", "ab", "bc", "abc", "z", "🌊", "中", "é", "👁",
                            " ", "  ", "\n", "<s>", "<unk>", "<tag>", "</s>");
            try (var out = Files.newBufferedWriter(dir.resolve("input"), java.nio.file.StandardOpenOption.APPEND)) {
                for (int i = 0; i < 3000; i++) {
                    var s = new StringBuilder();
                    for (int j = 0; j < i % 37; j++) s.append(parts.get(random.nextInt(parts.size())));
                    out.write(HexFormat.of().formatHex(s.toString().getBytes(UTF_8)));
                    out.newLine();
                }
            }
        } else {
            GemmaReplay.verify(dir, tokenizer, 7000);
        }
    }
}
