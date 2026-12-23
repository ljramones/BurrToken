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

    /** Explicit opt-in. Only the vocabulary of this Gemma 3 variant has been replayed. */
    public static ModelCatalog experimentalSentencePieceModels() {
        return new ModelCatalog(List.of(new Binding(new Model("gemma-3-1b-it", "Q4_K_M"),
                "burr.spm-bpe.v1:56953b4d2cc40617ada1ee2a2cc095983d0076830454445f47d8b1da0f22b622",
                "llama.cpp b13368", List.of())));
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

    private static void register(Map<Model, Binding> index, Model key, Binding binding) {
        if (index.putIfAbsent(key, binding) != null) throw new IllegalArgumentException("Duplicate model binding");
    }

    /** Construct the definition lazily so unsupported tokenizer rules have a distinct outcome.
     * A loader returning null means metadata is unavailable. Malformed definitions propagate. */
    public Resolution resolve(Model model, java.util.function.Supplier<TokenizerDefinition> loader) {
        var binding = Optional.ofNullable(entries.get(model));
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
