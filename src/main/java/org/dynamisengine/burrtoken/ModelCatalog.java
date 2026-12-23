package org.dynamisengine.burrtoken;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Offline model bindings. Pins and oracle references come from the caller's trusted manifest. */
public final class ModelCatalog {
    public record Model(String name, String revision) {
        public Model {
            if (name.isBlank() || revision.isBlank()) throw new IllegalArgumentException("Missing model or revision");
        }
    }

    public record Binding(Model model, String definitionId, String reference, List<String> aliases) {
        public Binding {
            Objects.requireNonNull(model);
            if (definitionId.isBlank() || reference.isBlank()) throw new IllegalArgumentException("Incomplete binding");
            aliases = List.copyOf(aliases);
        }
    }

    public enum Status { PIN_MATCH, UNPINNED, MISSING_METADATA, UNSUPPORTED_RULE, PIN_MISMATCH }

    public record Resolution(Status status, Optional<Binding> binding, Optional<Tokenizer> tokenizer) {
        /** Require a matching caller pin before making model-specific claims. */
        public Tokenizer requireMatch() {
            if (status != Status.PIN_MATCH) throw new IllegalStateException(status.name());
            return tokenizer.orElseThrow();
        }
    }

    private final Map<Model, Binding> entries;

    /** Pins for the exact GGUF vocabulary variants recorded in qualification/profiles.
     * Revision names identify tokenizer fixtures, not model weight digests. */
    public static ModelCatalog referenceModels() {
        String llama = "burr.llama31-bpe.v1:18dce9a168352b6fb4fbcd86a0a0355b68b3488f16db6a889e3c70370594d3e3";
        String oracle = "llama.cpp b12977";
        return new ModelCatalog(List.of(
                new Binding(new Model("Meta-Llama-3.1-8B-Instruct", "Q4_K_M"), llama, oracle, List.of()),
                new Binding(new Model("Llama-3.2-1B-Instruct", "Q4_K_M"), llama, oracle, List.of()),
                new Binding(new Model("Qwen3-0.6B", "Q8_0"),
                        "burr.bpe.v1:4a7da5ed79088cc27346212f2267bbe47b35030daee9a43717487584cbce2e76",
                        oracle, List.of()),
                new Binding(new Model("gpt-oss-20b", "MXFP4"),
                        "burr.bpe.v1:e0b58e3130ae88ebca6d7ce69bd3227ba4d26cc85ee6d47ad9136bfedf9d9986",
                        oracle, List.of())));
    }

    /** Exact vocabulary fixtures from llama.cpp b12977. These names do not identify model weights. */
    public static ModelCatalog experimentalSurveyModels() {
        return new ModelCatalog(List.of(
                new Binding(new Model("ggml-vocab-deepseek-llm", "b12977"),
                        "burr.bpe.v1:01aefb2316145fdf3bef9e49b885409f7566d4442530c1a477d972c53ff9f513",
                        "llama.cpp 1579b0254527", List.of()),
                new Binding(new Model("ggml-vocab-deepseek-coder", "b12977"),
                        "burr.bpe.v1:8176cdc8ef8c5919b6c953ae28f2df1fcc35bacee002e556f362ae8bdb985789",
                        "llama.cpp 1579b0254527", List.of()),
                new Binding(new Model("ggml-vocab-qwen35", "b12977"),
                        "burr.bpe.v1:9361c2711b6c171190922e8c51c679318797f88982b87542eb4a1f7e50257830",
                        "llama.cpp 1579b0254527", List.of()),
                new Binding(new Model("ggml-vocab-mpt", "b12977"),
                        "burr.bpe.v1:feb56c2719a0e8f4cfa52ce0cb939688305cee45cc511244a7114d791da240ea",
                        "llama.cpp 1579b0254527", List.of()),
                new Binding(new Model("ggml-vocab-refact", "b12977"),
                        "burr.bpe.v1:6002e32c845f77288258937bd9bae6a8b57f821bcfd885ab0987486bee474d06",
                        "llama.cpp 1579b0254527", List.of()),
                new Binding(new Model("ggml-vocab-falcon", "b12977"),
                        "burr.bpe.v1:0b873d7a5d69f595889e84828a2d5bf114a518d8b66a6dd02fdac7d964ba5272",
                        "llama.cpp 1579b0254527", List.of()),
                new Binding(new Model("ggml-vocab-starcoder", "b12977"),
                        "burr.bpe.v1:37728a35f56b4e3db5efcf6bba086960de6128a8d6c6ae24c8a39c91ff2964db",
                        "llama.cpp 1579b0254527", List.of()),
                new Binding(new Model("ggml-vocab-llama-bpe", "b12977"),
                        "burr.bpe.v1:e1fcdf0cb61441785cb4b8c7cc012c816081ac6b17ca803ba0869bf693b301e9",
                        "llama.cpp 1579b0254527", List.of())));
    }

    /** Explicit opt-in to scored BPE vocabulary pins. */
    public static ModelCatalog experimentalSentencePieceModels() {
        return new ModelCatalog(List.of(
                new Binding(new Model("llava", "13b"),
                        "burr.spm-bpe.v1:94ee4a3b89a207df28ba0b652926017d5323c85dfe79fad6d31b2cfbdb4c1956",
                        "llama.cpp b13368", List.of()),
                new Binding(new Model("gemma-3-1b-it", "Q4_K_M"),
                "burr.spm-bpe.v1:56953b4d2cc40617ada1ee2a2cc095983d0076830454445f47d8b1da0f22b622",
                "llama.cpp b13368", List.of())));
    }

    /** Vocabulary-only pins. These bindings identify the local tokenizer variants, not the weights. */
    public static ModelCatalog experimentalRankedModels() {
        String oracle = "llama.cpp b13368";
        return new ModelCatalog(List.of(
                new Binding(new Model("gemma-4-12b-coder", "Q4_K_M"),
                        "burr.gemma4-bpe.v1:c7feb144d0de1482ce215002dd49d635fab31819158fa51a4c91122af8a779b4",
                        oracle, List.of()),
                new Binding(new Model("mistral-nemo", "12b"),
                        "burr.bpe.v1:882230dc0fc62adca758e5ae6998b9953ba8bb8f54aba6a891cc1cb901ab668c",
                        oracle, List.of()),
                new Binding(new Model("mistral-small3.2", "24b"),
                        "burr.bpe.v1:46068dd4cd5531cf59d681f805196b8b78f0a9d8b2f0d47289dd7d946992ebe1",
                        oracle, List.of())));
    }

    /** Both inspected embedding models use the same uncased GGUF WordPiece definition. */
    public static ModelCatalog experimentalEmbeddingModels() {
        String id = "burr.bert-wordpiece.v1:916484dd490280929140141fdbf0ded475265001795d3f2ae2cce65c66829e3f";
        return new ModelCatalog(List.of(
                new Binding(new Model("mxbai-embed-large", "bert-30522"), id, "llama.cpp b13368", List.of()),
                new Binding(new Model("nomic-embed-text", "bert-30522"), id, "llama.cpp b13368", List.of())));
    }

    public ModelCatalog(List<Binding> bindings) {
        var index = new HashMap<Model, Binding>();
        for (var binding : bindings) {
            register(index, binding.model(), binding);
            for (String alias : binding.aliases())
                register(index, new Model(alias, binding.model().revision()), binding);
        }
        entries = Map.copyOf(index);
    }

    /** Look up an exact model revision or its registered alias without loading a vocabulary. */
    public Optional<Binding> binding(Model model) {
        return Optional.ofNullable(entries.get(model));
    }

    boolean containsDefinition(String id) {
        return entries.values().stream().anyMatch(binding -> binding.definitionId().equals(id));
    }

    private static void register(Map<Model, Binding> index, Model key, Binding binding) {
        if (index.putIfAbsent(key, binding) != null) throw new IllegalArgumentException("Duplicate model binding");
    }

    /** Construct the definition lazily so unsupported tokenizer rules have a distinct outcome.
     * A loader returning null means metadata is unavailable. Malformed definitions propagate. */
    public Resolution resolve(Model model, java.util.function.Supplier<TokenizerDefinition> loader) {
        var binding = binding(model);
        try {
            var definition = loader.get();
            if (definition == null) return new Resolution(Status.MISSING_METADATA, binding, Optional.empty());
            Tokenizer tokenizer = binding.isPresent()
                    ? Tokenizer.prepare(definition, binding.get().definitionId()) : Tokenizer.prepare(definition);
            return new Resolution(binding.isPresent() ? Status.PIN_MATCH : Status.UNPINNED,
                    binding, Optional.of(tokenizer));
        } catch (InvalidArgument e) {
            var status = switch (e.code()) {
                case IDENTITY_MISMATCH -> Status.PIN_MISMATCH;
                case UNSUPPORTED_RULE -> Status.UNSUPPORTED_RULE;
                default -> throw e;
            };
            return new Resolution(status, binding, Optional.empty());
        }
    }
}
