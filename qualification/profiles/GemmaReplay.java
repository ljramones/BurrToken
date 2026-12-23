package org.dynamisengine.burrtoken;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Offline vocabulary-only check against qualification/profiles/{any,attr,dec}.cpp. */
public final class GemmaReplay {
    public static void main(String[] args) throws Exception {
        var kv = ProfileCheck.gguf(Path.of(args[0]));
        var dir = Path.of(args[1]);
        String[] pieces = (String[]) kv.get("ggml.tokens");
        int[] types = Arrays.stream((long[]) kv.get("ggml.token_type")).mapToInt(Math::toIntExact).toArray();
        int bos = Math.toIntExact((long) kv.get("ggml.bos_token_id"));
        int eos = Math.toIntExact((long) kv.get("ggml.eos_token_id"));
        String pre = (String) kv.get("ggml.pre");
        String[] merges = (String[]) kv.get("ggml.merges");
        var names = Arrays.asList(pieces);
        String family = (String) kv.get("ggml.model");
        boolean spm = "llama".equals(family);
        boolean legacy = spm && pre == null;
        boolean prefix = Long.valueOf(1).equals(kv.getOrDefault("ggml.add_space_prefix", spm ? 1L : 0L));
        if (prefix != legacy || kv.containsKey("ggml.add_space_prefix") &&
                !Long.valueOf(prefix ? 1 : 0).equals(kv.get("ggml.add_space_prefix")))
            throw new IllegalArgumentException("Unexpected space-prefix setting");
        var model = switch (family) {
            case "llama" -> {
                if (legacy) yield new ModelCatalog.Model("llava", "13b");
                if (!"default".equals(pre)) throw new IllegalArgumentException("Unexpected Gemma 3 pre-tokenizer");
                yield new ModelCatalog.Model("gemma-3-1b-it", "Q4_K_M");
            }
            case "gemma4" -> new ModelCatalog.Model("gemma-4-12b-coder", "Q4_K_M");
            case "gpt2" -> switch (pre) {
                case "tekken" -> new ModelCatalog.Model("mistral-nemo", "12b");
                case "llama-bpe" -> new ModelCatalog.Model("mistral-small3.2", "24b");
                default -> throw new IllegalArgumentException("Unexpected Mistral pre-tokenizer");
            };
            default -> throw new IllegalArgumentException("Unexpected model");
        };
        var definition = switch (family) {
            case "llama" -> TokenizerDefinition.experimentalSentencePiece(pieces, types,
                    (float[]) kv.get("ggml.scores"), bos, eos, prefix,
                    legacy ? new int[0] : new int[]{names.indexOf("<end_of_turn>"), names.indexOf("</s>")});
            case "gemma4" -> TokenizerDefinition.experimentalGemma4(pieces, types, merges, bos, eos,
                    names.indexOf("<turn|>"), names.indexOf("<|tool_response>"));
            case "gpt2" -> TokenizerDefinition.experimentalBpe(pre, Map.of("clean_spaces", "llama-bpe".equals(pre)),
                    pieces, types, merges, bos, eos);
            default -> throw new IllegalArgumentException("Unknown fixture");
        };
        var catalog = spm ? ModelCatalog.experimentalSentencePieceModels() : ModelCatalog.experimentalRankedModels();
        var tokenizer = catalog.resolve(model, () -> definition).requireMatch();
        var loaded = GgufTokenizer.loadExperimental(Path.of(args[0]));
        if (!loaded.definitionId().equals(tokenizer.definitionId())) throw new AssertionError("GGUF identity");
        tokenizer = loaded;
        if (args.length == 3 && args[2].equals("generate")) {
            try (var writer = Files.newBufferedWriter(dir.resolve("input"), java.nio.file.StandardOpenOption.APPEND)) {
                for (String example : List.of("", "<bos>", "<eos>", "<pad>", "<unk>", "<unused0>", "<end_of_turn>",
                        "<start_of_turn>", "<0x41>", "<|tool_response>", "<mask>", "[multimodal]", "a\n\nb", "▁",
                        " ", "a   b", "\0", "abc\0xyz", "あ👩🏽‍💻", "𝄞")) {
                    writer.write(HexFormat.of().formatHex(example.getBytes(UTF_8)));
                    writer.newLine();
                }
                for (int i = 0; i < pieces.length; i++) {
                    if (types[i] != 3 && types[i] != 4) continue;
                    writer.write(HexFormat.of().formatHex(("a" + pieces[i] + "b").getBytes(UTF_8)));
                    writer.newLine();
                }
            }
            return;
        }
        long specialCount = Arrays.stream(types).filter(type -> type == 3 || type == 4).count();
        verify(dir, tokenizer, 4020 + specialCount);
    }

    static void verify(Path dir, Tokenizer tokenizer, long expectedRows) throws Exception {
        verify(dir, tokenizer, expectedRows, false);
    }

    static void verify(Path dir, Tokenizer tokenizer, long expectedRows, boolean skipMissing) throws Exception {
        int vocabulary = tokenizer.vocabularySize();
        try (var rows = Files.newBufferedReader(dir.resolve("pieces"))) {
            for (int id = 0; id < vocabulary; id++) {
                for (boolean render : List.of(false, true)) {
                    if (!HexFormat.of().formatHex(tokenizer.tokenBytes(id, render)).equals(rows.readLine()))
                        throw new AssertionError("Piece mismatch " + id + " render " + render);
                }
            }
            if (rows.readLine() != null) throw new AssertionError("Unexpected piece rows");
        }
        var eog = new BitSet();
        for (String row : Files.readAllLines(dir.resolve("attrs"))) {
            var columns = row.split(" ");
            if (columns[2].equals("1")) eog.set(Integer.parseInt(columns[0]));
        }
        for (int i = 0; i < vocabulary; i++)
            if (tokenizer.isEndOfGeneration(i) != eog.get(i)) throw new AssertionError("End token mismatch");
        var input = Files.readAllLines(dir.resolve("input"));
        if (input.size() != expectedRows) throw new AssertionError("Missing cases");
        int mismatches = 0, decodeErrors = 0;
        for (int parse = 0; parse <= 1; parse++) {
            var options = new EncodeOptions(false, parse == 1, skipMissing);
            var ids = Files.readAllLines(dir.resolve("ids" + parse));
            var plain = Files.readAllLines(dir.resolve("dec" + parse + "0"));
            var rendered = Files.readAllLines(dir.resolve("dec" + parse + "1"));
            if (ids.size() != input.size() || plain.size() != input.size() || rendered.size() != input.size())
                throw new AssertionError("Incomplete oracle rows");
            for (int i = 0; i < input.size(); i++) {
                byte[] bytes = HexFormat.of().parseHex(input.get(i));
                String text = new String(bytes, UTF_8);
                int[] expected = ids.get(i).isEmpty() ? new int[0] :
                        Arrays.stream(ids.get(i).split(" ")).mapToInt(Integer::parseInt).toArray();
                int[] actual = tokenizer.encode(text, options);
                if (!Arrays.equals(expected, actual)) {
                    if (++mismatches <= 5) System.out.println("ID mismatch row " + i + " parse " + parse);
                }
                if (!Arrays.equals(actual, tokenizer.encodeUtf8(bytes, 0, bytes.length, options)) ||
                        actual.length != tokenizer.count(text, options) ||
                        actual.length != tokenizer.countUtf8(bytes, 0, bytes.length, options))
                    throw new AssertionError("Count or UTF-8 mismatch");
                for (boolean render : List.of(false, true)) {
                    var output = tokenizer.decode(expected, render);
                    if (!HexFormat.of().formatHex(output.getBytes(UTF_8)).equals((render ? rendered : plain).get(i))) {
                        if (++decodeErrors <= 5) System.out.println("Decode mismatch row " + i + " parse " + parse);
                    }
                    var stream = tokenizer.newDecoder(render);
                    int cut = expected.length / 2;
                    if (!output.equals(stream.accept(Arrays.copyOf(expected, cut)) +
                            stream.accept(Arrays.copyOfRange(expected, cut, expected.length)) + stream.finish()))
                        throw new AssertionError("Streaming mismatch");
                }
            }
        }
        System.out.println(tokenizer.definitionId() + " cases=" + input.size() + " vocabulary=" + vocabulary +
                " ID mismatches=" + mismatches + " decode mismatches=" + decodeErrors);
        if (mismatches != 0 || decodeErrors != 0) throw new AssertionError("Oracle discrepancy");
    }
}
