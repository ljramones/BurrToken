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
        if (!"llama".equals(kv.get("ggml.model")) || !"default".equals(kv.get("ggml.pre"))
                || !Long.valueOf(0).equals(kv.get("ggml.add_space_prefix")))
            throw new IllegalArgumentException("Expected Gemma 3 fixture");
        String[] pieces = (String[]) kv.get("ggml.tokens");
        int[] types = Arrays.stream((long[]) kv.get("ggml.token_type")).mapToInt(Math::toIntExact).toArray();
        var definition = TokenizerDefinition.experimentalSentencePiece(pieces, types, (float[]) kv.get("ggml.scores"),
                Math.toIntExact((long) kv.get("ggml.bos_token_id")), Math.toIntExact((long) kv.get("ggml.eos_token_id")),
                false, Arrays.asList(pieces).indexOf("<end_of_turn>"), Arrays.asList(pieces).indexOf("</s>"));
        var tokenizer = ModelCatalog.experimentalSentencePieceModels()
                .resolve(new ModelCatalog.Model("gemma-3-1b-it", "Q4_K_M"), () -> definition).requireMatch();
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
        try (var rows = Files.newBufferedReader(dir.resolve("pieces"))) {
            for (int id = 0; id < pieces.length; id++) {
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
        for (int i = 0; i < pieces.length; i++)
            if (tokenizer.isEndOfGeneration(i) != eog.get(i)) throw new AssertionError("End token mismatch");
        var input = Files.readAllLines(dir.resolve("input"));
        if (input.size() != 10434) throw new AssertionError("Missing cases");
        int mismatches = 0, decodeErrors = 0;
        for (int parse = 0; parse <= 1; parse++) {
            var options = new EncodeOptions(false, parse == 1);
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
        System.out.println(tokenizer.definitionId() + " cases=" + input.size() + " vocabulary=" + pieces.length +
                " ID mismatches=" + mismatches + " decode mismatches=" + decodeErrors);
        if (mismatches != 0 || decodeErrors != 0) throw new AssertionError("Oracle discrepancy");
    }
}
