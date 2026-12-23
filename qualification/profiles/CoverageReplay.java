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
            case "smollm" -> "burr.bpe.v1:846a403d451d6bfaaa9accc818c6277c5e02389205170d3a08e0f65272b29f96";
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
        int expectedRefusals = switch (name) {
            case "falcon" -> 3076;
            case "smollm" -> 1834;
            default -> 0;
        };
        boolean direct = List.of("llama-3.2", "gpt-2", "smollm", "qwen2", "qwen3", "gpt-oss").contains(name);
        for (boolean parse : List.of(false, true)) {
            var options = new EncodeOptions(false, parse);
            if ((t.utf8Path(options) == Tokenizer.Utf8Path.DIRECT) != direct)
                throw new AssertionError("Unexpected input path");
        }
        System.out.println(name + " " + t.encoderPath() + " " + t.utf8Path(new EncodeOptions(false, false)));
        GemmaReplay.verify(dir, t, 4000, expectedRefusals != 0);
        if (direct) checkSlices(t);
        if (name.equals("qwen2") || name.equals("qwen3") || name.equals("gpt-oss")) checkWide(t);
        if (expectedRefusals != 0) checkStrict(t, dir, expectedRefusals);
    }

    /** Exercise every upper-range spelling that represents complete UTF-8, including
     * when the piece is embedded in a larger word. A spelling can re-split into several IDs. */
    private static void checkWide(Tokenizer t) {
        int checked = 0, partial = 0;
        var options = new EncodeOptions(false, false);
        var kept = t.newEncoder(t.newWordTable(1));
        var observed = new java.util.BitSet();
        for (int id = 1 << 17; id < t.vocabularySize(); id++) {
            byte[] piece = t.tokenBytes(id, true);
            String text = new String(piece, UTF_8);
            if (!Arrays.equals(piece, text.getBytes(UTF_8))) {
                partial++;
                continue;
            }
            for (String input : List.of(text, "a" + text + "z")) {
                int[] expected = t.encodeReference(input, options);
                for (int value : expected) if (value >= 1 << 17) observed.set(value);
                byte[] bytes = input.getBytes(UTF_8);
                if (!Arrays.equals(expected, kept.encodeUtf8(bytes, 0, bytes.length, options))
                        || !Arrays.equals(expected, kept.encode(input, options))
                        || expected.length != kept.countUtf8(bytes, 0, bytes.length, options))
                    throw new AssertionError("Wide token mismatch at " + id);
                checked++;
            }
        }
        kept.clear();
        if (observed.isEmpty()) throw new AssertionError("No wide IDs reached");
        System.out.println("Wide comparisons=" + checked + " partial spellings=" + partial
                + " distinct high IDs=" + observed.cardinality());
    }

    private static void checkSlices(Tokenizer t) throws Exception {
        var rows = Files.readAllLines(Path.of("qualification/conformance/utf8-cases.tsv"));
        if (rows.size() != 1546) throw new AssertionError("Incomplete UTF-8 cases");
        var kept = t.newEncoder(t.newWordTable(1));
        for (String row : rows) {
            String[] f = row.split("\t", -1);
            byte[] bytes = HexFormat.of().parseHex(f[1]);
            int offset = Integer.parseInt(f[2]), length = Integer.parseInt(f[3]);
            var options = new EncodeOptions(f[4].equals("1"), f[5].equals("1"), true);
            if (f[6].equals("text")) {
                int[] expected = t.encode(new String(bytes, offset, length, UTF_8), options);
                if (!Arrays.equals(expected, kept.encodeUtf8(bytes, offset, length, options))
                        || kept.countUtf8(bytes, offset, length, options) != expected.length)
                    throw new AssertionError("UTF-8 slice mismatch");
            } else {
                for (boolean count : List.of(false, true)) {
                    try {
                        if (count) kept.countUtf8(bytes, offset, length, options);
                        else kept.encodeUtf8(bytes, offset, length, options);
                        throw new AssertionError("Accepted invalid slice");
                    } catch (InvalidArgument e) {
                        if (!(e.code() + " " + e.unit() + " " + e.position()).equals(f[6])) throw e;
                    } catch (IndexOutOfBoundsException e) {
                        if (!f[6].equals("range")) throw e;
                    }
                }
            }
        }
        kept.clear();
        System.out.println("UTF-8 slices=" + rows.size());
    }

    private static void checkStrict(Tokenizer t, Path dir, int expectedRefusals) throws Exception {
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
        System.out.println("Strict refusals=" + refusals);
        if (refusals != expectedRefusals) throw new AssertionError("Unexpected refusal count");
    }
}
