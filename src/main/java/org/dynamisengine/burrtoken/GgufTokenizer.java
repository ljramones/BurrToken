package org.dynamisengine.burrtoken;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.dynamisengine.burrtoken.GgufMetadata.check;

/**
 * Offline tokenizer discovery from local GGUF metadata. No inference or chat rendering.
 * Format and unsupported metadata errors produce IOException. Definition and identity
 * failures use the same exceptions as Tokenizer.prepare.
 */
public final class GgufTokenizer {
    private GgufTokenizer() {}

    /** Load an established byte-level profile without asserting model identity. */
    public static Tokenizer load(Path file) throws IOException {
        return Tokenizer.prepare(definition(file, false));
    }

    /** Require a previously trusted schema-qualified definition ID. */
    public static Tokenizer load(Path file, String expectedDefinitionId) throws IOException {
        return Tokenizer.prepare(definition(file, false), expectedDefinitionId);
    }

    /** Additionally allow experimental definitions matching a built-in experimental catalog. */
    public static Tokenizer loadExperimental(Path file) throws IOException {
        var definition = definition(file, true);
        String id = definition.schema() + ":" + definition.identity();
        if (!ModelCatalog.experimentalRankedModels().containsDefinition(id)
                && !ModelCatalog.experimentalSentencePieceModels().containsDefinition(id)
                && !ModelCatalog.experimentalEmbeddingModels().containsDefinition(id)
                && !ModelCatalog.experimentalSurveyModels().containsDefinition(id))
            throw new IOException("Experimental GGUF requires a trusted definition ID");
        return Tokenizer.prepare(definition);
    }

    /** Load an experimental profile using an independent caller pin, including T5-format Unigram. */
    public static Tokenizer loadExperimental(Path file, String expectedDefinitionId) throws IOException {
        return Tokenizer.prepare(definition(file, true), expectedDefinitionId);
    }

    private static TokenizerDefinition definition(Path path, boolean experimental) throws IOException {
        var fields = GgufMetadata.read(path);
        String model = (String) fields.get("model");
        String pre = (String) fields.get("pre");
        var pieces = (String[]) fields.get("tokens");
        var types = (int[]) fields.get("token_type");
        var merges = (String[]) fields.get("merges");
        var scores = (float[]) fields.get("scores");
        check(model != null && pieces != null && types != null && pieces.length == types.length);
        check(scores == null || scores.length == pieces.length);
        for (var entry : fields.entrySet()) {
            if (entry.getKey().endsWith("_token_id")) {
                int id = (int) entry.getValue();
                check(id >= 0 && id < pieces.length);
            }
        }
        int bos = id(fields, "bos_token_id");
        int eos = id(fields, "eos_token_id");
        boolean bert = model.equals("bert");
        boolean t5 = model.equals("t5");
        boolean spm = model.equals("llama");
        boolean prefix = (boolean) fields.getOrDefault("add_space_prefix", spm);
        check(!prefix || spm || t5);
        check(Objects.equals(fields.getOrDefault("remove_extra_whitespaces", false), t5));
        for (String flag : List.of("add_padding_token", "add_unknown_token", "add_sep_token"))
            check(!Boolean.TRUE.equals(fields.get(flag)));
        if (!bert) {
            for (String key : List.of("cls_token_id", "separator_token_id", "seperator_token_id"))
                check(!fields.containsKey(key));
        }
        if (!experimental) {
            check(model.equals("gpt2") && pre != null && merges != null);
            var flags = new HashMap<String, Boolean>();
            for (String flag : List.of("add_bos_token", "add_eos_token", "clean_spaces"))
                if (fields.containsKey(flag)) flags.put(flag, (Boolean) fields.get(flag));
            return new TokenizerDefinition(model, pre, flags, pieces, types, merges, bos, eos);
        }

        check(bos >= 0 && eos >= 0);
        check(!Boolean.FALSE.equals(fields.get("add_bos_token")) && !Boolean.TRUE.equals(fields.get("add_eos_token")));
        check(merges == null || model.equals("gpt2") || model.equals("gemma4"));
        boolean survey = model.equals("gpt2") && pre != null && switch (pre) {
            case "deepseek-llm", "deepseek-coder", "qwen35", "mpt", "refact", "falcon", "starcoder" -> true;
            // Earlier Llama vocabulary lacks controls required by the Llama 3.1 packed profile.
            case "llama-bpe" -> bos == 128000 && eos == 128001;
            default -> false;
        };
        boolean cleanup = bert || model.equals("gpt2") && pre != null &&
                List.of("llama-bpe", "mpt", "refact", "falcon", "starcoder").contains(pre);
        check(Objects.equals(fields.getOrDefault("clean_spaces", cleanup), cleanup));
        var names = Arrays.asList(pieces);
        int unknown = id(fields, "unknown_token_id");
        return switch (model) {
            case "gpt2" -> {
                check(merges != null && (survey || (bos == 1 && eos == 2 &&
                        ("tekken".equals(pre) || "llama-bpe".equals(pre)))));
                yield TokenizerDefinition.experimentalBpe(pre, Map.of("clean_spaces", cleanup),
                        pieces, types, merges, bos, eos);
            }
            case "llama" -> {
                check(scores != null && (pre == null ? prefix : pre.equals("default") && !prefix));
                int[] stops = pre == null ? new int[0] :
                        new int[]{names.indexOf("<end_of_turn>"), names.indexOf("</s>")};
                yield TokenizerDefinition.experimentalSentencePiece(pieces, types, scores, bos, eos, prefix, stops);
            }
            case "gemma4" -> {
                check(pre == null && merges != null);
                yield TokenizerDefinition.experimentalGemma4(pieces, types, merges, bos, eos,
                        names.indexOf("<turn|>"), names.indexOf("<|tool_response>"));
            }
            case "bert" -> {
                check(pre == null && unknown >= 0 && id(fields, "padding_token_id") >= 0);
                check(fields.getOrDefault("cls_token_id", bos).equals(bos));
                for (String alias : List.of("separator_token_id", "seperator_token_id"))
                    check(fields.getOrDefault(alias, eos).equals(eos));
                yield TokenizerDefinition.experimentalWordPiece(pieces, types, bos, eos, unknown,
                        id(fields, "padding_token_id"));
            }
            case "t5" -> {
                check(pre == null && prefix && scores != null && unknown >= 0);
                yield TokenizerDefinition.experimentalUnigram(pieces, types, scores, bos, eos, unknown);
            }
            default -> throw new IOException("Unsupported experimental GGUF profile");
        };
    }

    private static int id(Map<String, Object> fields, String name) {
        return (int) fields.getOrDefault(name, -1);
    }
}
