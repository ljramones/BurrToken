package org.dynamisengine.burrtoken;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Compare cataloged vocabulary fixtures with native, generated-corpus output. */
public final class CoverageReplay {
    public static void main(String[] args) throws Exception {
        String name = args[0];
        var file = Path.of(args[1]);
        var dir = Path.of(args[2]);
        var survey = ModelCatalog.experimentalSurveyModels().binding(
                new ModelCatalog.Model("ggml-vocab-" + name, "b12977"));
        var catalog = ModelCatalog.referenceModels();
        String pin = switch (name) {
            case "gpt-2" -> "burr.bpe.v1:e28d22c5512745a161d602a974e884d9d34908e2161e39823e8df2ea3dadaa55";
            case "qwen2" -> "burr.bpe.v1:0f6e9fb2653980a31fcdd7fba70c0b778a26f469a0c0c1bd24480dd9367f411a";
            case "llama-3.2" -> catalog.binding(new ModelCatalog.Model("Llama-3.2-1B-Instruct", "Q4_K_M"))
                    .orElseThrow().definitionId();
            case "qwen3" -> catalog.binding(new ModelCatalog.Model("Qwen3-0.6B", "Q8_0")).orElseThrow().definitionId();
            case "gpt-oss" -> catalog.binding(new ModelCatalog.Model("gpt-oss-20b", "MXFP4")).orElseThrow().definitionId();
            default -> survey.orElseThrow().definitionId();
        };
        var t = survey.isPresent() ? Tokenizer.loadExperimental(file) : Tokenizer.load(file, pin);
        if (!t.definitionId().equals(pin)) throw new AssertionError("Wrong fixture");
        boolean falcon = name.equals("falcon");
        for (boolean parse : List.of(false, true)) {
            var options = new EncodeOptions(false, parse);
            if ((t.utf8Path(options) == Tokenizer.Utf8Path.DIRECT) != name.equals("llama-3.2"))
                throw new AssertionError("Unexpected input path");
        }
        System.out.println(name + " " + t.encoderPath() + " " + t.utf8Path(new EncodeOptions(false, false)));
        GemmaReplay.verify(dir, t, 4000, falcon);
        if (falcon) checkStrict(t, dir);
    }

    private static void checkStrict(Tokenizer t, Path dir) throws Exception {
        int refusals = 0;
        for (String hex : Files.readAllLines(dir.resolve("input"))) {
            byte[] bytes = HexFormat.of().parseHex(hex);
            String text = new String(bytes, UTF_8);
            for (boolean parse : List.of(false, true)) {
                var options = new EncodeOptions(false, parse);
                var compatible = new EncodeOptions(false, parse, true);
                var expected = t.encode(text, compatible);
                int rejected = 0;
                for (boolean raw : List.of(false, true)) {
                    try {
                        var ids = raw ? t.encodeUtf8(bytes, 0, bytes.length, options) : t.encode(text, options);
                        if (!Arrays.equals(ids, expected)) throw new AssertionError("Strict ID mismatch");
                    } catch (InvalidArgument ex) {
                        if (ex.code() != TokenizerFailure.Code.UNREPRESENTABLE_INPUT) throw ex;
                        rejected++;
                    }
                }
                if (rejected == 1) throw new AssertionError("Inconsistent refusal");
                if (rejected == 2) refusals++;
            }
        }
        System.out.println("Falcon strict refusals=" + refusals);
        if (refusals != 3076) throw new AssertionError("Unexpected refusal count");
    }
}
