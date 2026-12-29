package org.dynamisengine.burrtoken;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import static org.dynamisengine.burrtoken.TokenizerFailure.Code.*;

/**
 * Caller-supplied model data. Instances snapshot all ordered arrays at construction.
 *
 * <p>The model and pre-tokenizer names are those of a GGUF file ({@code tokenizer.ggml.model} and
 * {@code tokenizer.ggml.pre}). {@code gpt2} with {@code llama-bpe} is the qualified Llama 3.1 profile. {@code gpt2} with
 * {@code gpt-2}, {@code smollm}, {@code qwen2} or {@code gpt-4o} uses the general byte-level path.
 * Other rules require an explicit experimental factory or a supported file loader.
 */
public final class TokenizerDefinition {
    public static final String PROFILE = "gpt2/llama-bpe";
    public static final String SCHEMA = "burr.llama31-bpe.v1";
    /** The schema of the other byte-level families. Their identity also covers the family's rules and flags. */
    public static final String BPE_SCHEMA = "burr.bpe.v1";
    private static final int VOCABULARY_SIZE = 128_256;
    private static final int MAX_VOCABULARY = 1 << 20;
    /** Settings a general family may give either way. They change the defaults of encoding and decoding, not the IDs. */
    private static final java.util.Set<String> FREE = java.util.Set.of("add_bos_token", "add_eos_token", "clean_spaces");
    private static final int MAX_MERGES = 1_000_000;
    private static final int MAX_ENTRY_CHARS = 4096;
    private static final long MAX_TOTAL_CHARS = 64L * 1024 * 1024;
    private static final Map<String, Boolean> FLAGS = Map.of(
            "add_bos_token", true, "clean_spaces", true, "add_eos_token", false,
            "add_sep_token", false, "add_space_prefix", false, "remove_extra_whitespaces", false,
            "normalizer.nfc", false, "normalizer.lowercase", false, "normalizer.strip_accents", false);

    public static final String GEMMA4_SCHEMA = "burr.gemma4-bpe.v1";
    public static final String SPM_SCHEMA = "burr.spm-bpe.v1";
    public static final String UNIGRAM_SCHEMA = "burr.unigram.v1";
    public static final String WORDPIECE_SCHEMA = "burr.bert-wordpiece.v1";
    private final int unknown;
    private final boolean phi3;
    private final boolean jsonSubword;
    /** Validated BERT template of a tokenizer.json WordPiece definition: 0 none, 1 single only, 2 single and pair. */
    private final int bertTemplate;
    private final float[] scores;
    private final int[] stops;
    private final String[] vocabulary;
    private final int[] tokenTypes;
    private final String[] merges;
    private final int bos;
    private final int eos;
    /** Null for the qualified Llama 3.1 profile. */
    private final Profile profile;
    private final Map<String, Boolean> flags;

    /**
     * Flags are tokenizer setting names without the tokenizer.ggml prefix.
     * Omitted flags take the defaults of the qualified profile.
     */
    public TokenizerDefinition(String model, String preTokenizer, Map<String, Boolean> flags,
                               String[] vocabulary, int[] tokenTypes, String[] merges, int bos, int eos) {
        this(model, preTokenizer, flags, vocabulary, tokenTypes, merges, bos, eos, false);
    }

    /**
     * Explicit opt-in to unqualified survey splitting rules for byte-level BPE.
     * Requires an explicit clean_spaces setting. No model identity or default is inferred.
     */
    public static TokenizerDefinition experimentalBpe(String preTokenizer, Map<String, Boolean> flags,
            String[] vocabulary, int[] tokenTypes, String[] merges, int bos, int eos) {
        if (flags == null || flags.get("clean_spaces") == null || preTokenizer == null)
            throw new InvalidArgument(INVALID_DEFINITION, "Survey profiles require a name and clean_spaces");
        return new TokenizerDefinition("gpt2", preTokenizer, flags, vocabulary, tokenTypes, merges, bos, eos, true);
    }

    /**
     * Byte-level BPE whose splitting and Unicode normalization the application chooses: a general family's rules, no
     * splitting, or its own expression ({@link Splitting}), optionally after NFC, NFD, NFKC or NFKD normalization of the
     * ordinary text between controls. Normalization requires a token for every byte that can occur in UTF-8.
     *
     * <p>Token types are used exactly as given: no token is promoted to a control by its spelling, as GGUF-style
     * families do. Decoding tidies spaces only when a family that does so is chosen. Such a definition is not
     * qualified against llama.cpp. Its identity records the splitting, the normalization and the definition data, so it
     * never equals the identity of a named family's definition. It always uses the general encoder.
     *
     * @param normalization null for none
     * @since 2.1.0
     */
    public static TokenizerDefinition customBpe(Splitting splitting, java.text.Normalizer.Form normalization,
            String[] vocabulary, int[] tokenTypes, String[] merges, int bos, int eos) {
        if (splitting == null) throw new InvalidArgument(INVALID_DEFINITION, "Missing splitting");
        Profile profile = Profile.custom(splitting, normalization);
        return new TokenizerDefinition("gpt2", profile.name, Map.of(), vocabulary, tokenTypes, merges, bos, eos, false, profile);
    }

    private TokenizerDefinition(String model, String preTokenizer, Map<String, Boolean> flags,
            String[] vocabulary, int[] tokenTypes, String[] merges, int bos, int eos, boolean experimental) {
        this(model, preTokenizer, flags, vocabulary, tokenTypes, merges, bos, eos, experimental, null);
    }

    static TokenizerDefinition jsonBpe(Profile profile, String[] tokens, int[] types, String[] merges, int bos, int eos) {
        return new TokenizerDefinition("gpt2", profile.name, Map.of(), tokens, types, merges, bos, eos, false, profile);
    }

    private TokenizerDefinition(String model, String preTokenizer, Map<String, Boolean> flags,
            String[] vocabulary, int[] tokenTypes, String[] merges, int bos, int eos, boolean experimental, Profile json) {
        jsonSubword = false;
        bertTemplate = 0;
        unknown = -1;
        phi3 = false;
        scores = null;
        stops = null;
        boolean llama = !experimental && "gpt2".equals(model) && "llama-bpe".equals(preTokenizer);
        profile = json != null ? json : experimental ? Profile.experimental(preTokenizer, flags.get("clean_spaces"))
                : llama || !"gpt2".equals(model) || preTokenizer == null ? null : Profile.GENERAL.get(preTokenizer);
        if (!llama && profile == null) {
            throw new InvalidArgument(UNSUPPORTED_RULE, "Unsupported tokenizer profile");
        }
        if (flags == null || vocabulary == null || tokenTypes == null || merges == null) {
            throw new InvalidArgument(INVALID_DEFINITION, "Missing definition data");
        }
        for (var flag : flags.entrySet()) {
            if (flag.getKey() == null || flag.getValue() == null) throw new InvalidArgument(UNSUPPORTED_RULE, "Unsupported tokenizer setting");
            boolean free = !llama && FREE.contains(flag.getKey());
            if (!free && !flag.getValue().equals(FLAGS.get(flag.getKey()))) {
                throw new InvalidArgument(UNSUPPORTED_RULE, "Unsupported tokenizer setting");
            }
        }
        this.flags = new TreeMap<>(flags);
        if (llama ? vocabulary.length != VOCABULARY_SIZE || tokenTypes.length != VOCABULARY_SIZE
                  : vocabulary.length == 0 || vocabulary.length > MAX_VOCABULARY || tokenTypes.length != vocabulary.length) {
            throw new InvalidArgument(INVALID_DEFINITION, "Invalid definition dimensions");
        }
        if (!llama && (bos < -1 || bos >= vocabulary.length || eos < -1 || eos >= vocabulary.length)) {
            throw new InvalidArgument(INVALID_DEFINITION, "Start or end token outside the vocabulary");
        }
        if (merges.length > MAX_MERGES) {
            throw new InvalidArgument(LIMIT_EXCEEDED, "Too many merge rules");
        }
        this.vocabulary = vocabulary.clone();
        this.tokenTypes = tokenTypes.clone();
        this.merges = merges.clone();
        this.bos = bos;
        this.eos = eos;
        long count = validateText(this.vocabulary, 0, TokenizerFailure.Unit.TOKEN_INDEX);
        validateText(this.merges, count, TokenizerFailure.Unit.MERGE_RANK);
    }

    /**
     * Opt in to scored SentencePiece BPE with UTF-8 byte fallback and space escaping.
     * Pass GGUF token types and explicitly identify any additional end-of-generation
     * tokens. These are treated as controls. No other normalization is applied.
     */
    public static TokenizerDefinition experimentalSentencePiece(String[] vocabulary, int[] types,
            float[] scores, int bos, int eos, boolean addSpacePrefix, int... additionalStops) {
        return new TokenizerDefinition(vocabulary, types, scores, null, bos, eos, addSpacePrefix, false, additionalStops);
    }

    /** Opt in to Gemma 4 ranked raw-text merges. Supply the ordered GGUF merge table. */
    public static TokenizerDefinition experimentalGemma4(String[] vocabulary, int[] types,
            String[] merges, int bos, int eos, int... additionalStops) {
        if (merges == null || merges.length == 0 || merges.length > MAX_MERGES)
            throw new InvalidArgument(INVALID_DEFINITION, "Invalid Gemma 4 merge table");
        return new TokenizerDefinition(vocabulary, types, null, merges, bos, eos, false, false, additionalStops);
    }

    /** Opt-in Phi-3 scored BPE with right-stripping special tokens. */
    public static TokenizerDefinition experimentalPhi3(String[] vocabulary, int[] types, float[] scores,
            int bos, int eos, boolean addSpacePrefix, int... additionalStops) {
        return new TokenizerDefinition(vocabulary, types, scores, null, bos, eos, addSpacePrefix, true, additionalStops);
    }

    private TokenizerDefinition(String[] vocabulary, int[] types, float[] scores, String[] rawMerges, int bos, int eos,
                                boolean prefix, boolean phi3, int[] stops) {
        this(vocabulary, types, scores, rawMerges, bos, eos, prefix, phi3, stops, false);
    }

    static TokenizerDefinition jsonGemma(String[] tokens, int[] types, String[] merges, int bos, int eos) {
        return new TokenizerDefinition(tokens, types, null, merges, bos, eos, false, false, new int[0], true);
    }

    private TokenizerDefinition(String[] vocabulary, int[] types, float[] scores, String[] rawMerges, int bos, int eos,
                                boolean prefix, boolean phi3, int[] stops, boolean jsonGemma) {
        unknown = -1;
        jsonSubword = jsonGemma;
        bertTemplate = 0;
        this.phi3 = phi3;
        if (vocabulary == null || types == null || (scores == null && rawMerges == null) || stops == null ||
                vocabulary.length == 0 || vocabulary.length > MAX_VOCABULARY ||
                vocabulary.length != types.length || (scores != null && types.length != scores.length) || stops.length > types.length ||
                bos < -1 || bos >= types.length || eos < 0 || eos >= types.length)
            throw new InvalidArgument(INVALID_DEFINITION, "Invalid SentencePiece dimensions or controls");
        this.vocabulary = vocabulary.clone();
        this.tokenTypes = types.clone();
        this.scores = scores == null ? null : scores.clone();
        this.stops = java.util.Arrays.stream(stops).sorted().distinct().toArray();
        this.bos = bos;
        this.eos = eos;
        for (int id : this.stops)
            if (id < 0 || id >= types.length)
                throw new InvalidArgument(INVALID_DEFINITION, "Invalid end token");
        validateText(this.vocabulary, 0, TokenizerFailure.Unit.TOKEN_INDEX);
        if (this.scores != null) for (float value : this.scores)
            if (!Float.isFinite(value)) throw new InvalidArgument(INVALID_DEFINITION, "Non-finite token score");
        flags = Map.of("add_space_prefix", prefix);
        merges = rawMerges == null ? new String[0] : rawMerges.clone();
        validateText(merges, 0, TokenizerFailure.Unit.MERGE_RANK);
        profile = null;
    }

    /**
     * Opt-in T5-style Unigram. Uses space escaping, ASCII space collapse and a dummy prefix.
     * For vocabularies without precompiled normalization maps or byte fallback.
     */
    public static TokenizerDefinition experimentalUnigram(String[] pieces, int[] types, float[] scores,
            int bos, int eos, int unknown) {
        if (scores == null) throw new InvalidArgument(INVALID_DEFINITION, "Unigram scores required");
        return new TokenizerDefinition(pieces, types, scores, bos, eos, unknown, -1);
    }

    /**
     * Opt-in uncased BERT WordPiece with GGUF word-start markers. Supply CLS as BOS and
     * SEP as EOS. The caller adds any required trailing SEP explicitly.
     */
    public static TokenizerDefinition experimentalWordPiece(String[] pieces, int[] types, int cls,
            int sep, int unknown, int padding) {
        if (padding < 0 || cls < 0 || padding == cls || padding == sep)
            throw new InvalidArgument(INVALID_DEFINITION, "Invalid WordPiece controls");
        return new TokenizerDefinition(pieces, types, null, cls, sep, unknown, padding);
    }

    private TokenizerDefinition(String[] pieces, int[] types, float[] scores,
                                int bos, int eos, int unknown, int padding) {
        this(pieces, types, scores, bos, eos, unknown, padding, false);
    }

    TokenizerDefinition(String[] pieces, int[] types, float[] scores,
                        int bos, int eos, int unknown, int padding, boolean jsonSubword) {
        this(pieces, types, scores, bos, eos, unknown, padding, jsonSubword, 0);
    }

    /**
     * {@code bertTemplate} is not part of the identity: it is validated to be exactly the BERT template, so it decides only
     * whether model inputs are available, never an ID that {@code encode} returns.
     */
    TokenizerDefinition(String[] pieces, int[] types, float[] scores,
                        int bos, int eos, int unknown, int padding, boolean jsonSubword, int bertTemplate) {
        this.jsonSubword = jsonSubword;
        if (bertTemplate < 0 || bertTemplate > 2 || (bertTemplate > 0 && (!jsonSubword || scores != null || bos < 0 || padding < 0)))
            throw new InvalidArgument(INVALID_DEFINITION, "Invalid BERT template");
        this.bertTemplate = bertTemplate;
        if (pieces == null || types == null || pieces.length == 0 || pieces.length > MAX_VOCABULARY ||
                pieces.length != types.length || (scores != null && scores.length != pieces.length) ||
                unknown < 0 || unknown >= types.length || bos < -1 || bos >= types.length ||
                eos < 0 || eos >= types.length || padding >= types.length || bos == eos ||
                unknown == bos || unknown == eos || unknown == padding)
            throw new InvalidArgument(INVALID_DEFINITION, "Invalid subword definition");
        this.unknown = unknown;
        this.bos = bos;
        this.eos = eos;
        this.scores = scores == null ? null : scores.clone();
        vocabulary = pieces.clone();
        tokenTypes = types.clone();
        validateText(vocabulary, 0, TokenizerFailure.Unit.TOKEN_INDEX);
        if (this.scores != null) {
            for (float value : this.scores)
                if (!Float.isFinite(value)) throw new InvalidArgument(INVALID_DEFINITION, "Invalid score");
        }
        if (tokenTypes[unknown] != 2 && tokenTypes[unknown] != 3)
            throw new InvalidArgument(INVALID_DEFINITION, "Unknown ID must designate a special token");
        stops = padding < 0 ? new int[0] : new int[]{padding};
        flags = Map.of("add_space_prefix", scores != null);
        merges = new String[0];
        phi3 = false;
        profile = null;
    }

    int unknown() { return unknown; }
    boolean jsonSubword() { return jsonSubword; }
    boolean wordPiece() { return unknown >= 0 && scores == null; }
    boolean unigram() { return unknown >= 0 && scores != null; }
    boolean sentencePiece() { return stops != null; }
    boolean phi3() { return phi3; }
    boolean gemma4() { return sentencePiece() && unknown < 0 && scores == null; }
    float[] scores() { return scores.clone(); }
    int[] stops() { return stops.clone(); }
    boolean addSpacePrefix() { return flags.getOrDefault("add_space_prefix", false); }

    private static long validateText(String[] entries, long total, TokenizerFailure.Unit unit) {
        for (int index = 0; index < entries.length; index++) {
            String entry = entries[index];
            if (entry == null || entry.isEmpty()) {
                throw new InvalidArgument(INVALID_DEFINITION, unit, index, "Missing definition entry");
            }
            total += entry.length();
            if (entry.length() > MAX_ENTRY_CHARS || total > MAX_TOTAL_CHARS) {
                throw new InvalidArgument(LIMIT_EXCEEDED, unit, index, "Definition exceeds text limit");
            }
            for (int i = 0; i < entry.length(); i++) {
                if (Character.isSurrogate(entry.charAt(i))) {
                    if (!Character.isHighSurrogate(entry.charAt(i)) || ++i == entry.length()
                            || !Character.isLowSurrogate(entry.charAt(i))) {
                        throw new InvalidArgument(INVALID_DEFINITION, unit, index, "Malformed UTF-16 in definition");
                    }
                }
            }
        }
        return total;
    }

    String[] vocabulary() { return vocabulary.clone(); }
    int[] tokenTypes() { return tokenTypes.clone(); }
    String[] merges() { return merges.clone(); }
    int bos() { return bos; }
    int bertTemplate() { return bertTemplate; }
    int eos() { return eos; }
    Profile profile() { return profile; }
    String schema() {
        if (jsonSubword && gemma4()) return "burr.hf-gemma-bpe.v1";
        // v3: BertNormalizer and BertPreTokenizer follow the reference's stage order and Unicode data (BG2 WP3), and the
        // identity covers those tables. v1 and v2 identities and pins do not carry over.
        if (jsonSubword) return wordPiece() ? "burr.hf-wordpiece.v3" : "burr.hf-unigram.v1";
        if (wordPiece()) return WORDPIECE_SCHEMA;
        if (unigram()) return UNIGRAM_SCHEMA;
        if (phi3) return "burr.phi3-spm.v1";
        if (sentencePiece()) return gemma4() ? GEMMA4_SCHEMA : SPM_SCHEMA;
        return profile == null ? SCHEMA : BPE_SCHEMA;
    }
    /** Whether decoding tidies spaces before punctuation, as llama.cpp's clean_spaces does. */
    boolean cleanSpaces() {
        return wordPiece() || (!sentencePiece() && (profile == null || flags.getOrDefault("clean_spaces", profile.cleanSpaces)));
    }

    String identity() {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (var out = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest))) {
                if (sentencePiece()) {
                    writeText(out, schema());
                    out.writeInt(bos);
                    out.writeInt(eos);
                    if (unknown >= 0) out.writeInt(unknown);
                    if (wordPiece() && jsonSubword) {
                        for (String table : BertNormalizer.tables()) writeText(out, table);
                    } else if (wordPiece()) {
                        writeText(out, CharacterTable.runs());
                    }
                    out.writeBoolean(addSpacePrefix());
                    out.writeInt(stops.length);
                    for (int id : stops) out.writeInt(id);
                    out.writeInt(vocabulary.length);
                    for (int i = 0; i < vocabulary.length; i++) {
                        writeText(out, vocabulary[i]);
                        out.writeInt(tokenTypes[i]);
                        if (scores != null) out.writeFloat(scores[i]);
                    }
                    if (gemma4()) {
                        out.writeInt(merges.length);
                        for (String merge : merges) writeText(out, merge);
                    }
                    return HexFormat.of().formatHex(digest.digest());
                }
                if (profile != null) {
                    general(out);
                    return HexFormat.of().formatHex(digest.digest());
                }
                writeText(out, SCHEMA);
                out.writeInt(bos);
                out.writeInt(eos);
                Llama3CharacterClasses.writeTransitions(out);
                out.writeInt(vocabulary.length);
                for (int i = 0; i < vocabulary.length; i++) {
                    writeText(out, vocabulary[i]);
                    out.writeInt(tokenTypes[i]);
                }
                out.writeInt(merges.length);
                for (String merge : merges) writeText(out, merge);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("Cannot compute tokenizer identity", e);
        }
    }

    private void general(DataOutputStream out) throws IOException {
        writeText(out, BPE_SCHEMA);
        writeText(out, profile.name);
        out.writeInt(profile.rules.size());
        for (String rule : profile.rules) writeText(out, rule);
        out.writeBoolean(profile.wholeWords);
        writeText(out, CharacterTable.runs());
        out.writeInt(flags.size());
        for (var flag : flags.entrySet()) {
            writeText(out, flag.getKey());
            out.writeBoolean(flag.getValue());
        }
        out.writeInt(bos);
        out.writeInt(eos);
        out.writeInt(vocabulary.length);
        for (int i = 0; i < vocabulary.length; i++) {
            writeText(out, vocabulary[i]);
            out.writeInt(tokenTypes[i]);
        }
        out.writeInt(merges.length);
        for (String merge : merges) writeText(out, merge);
    }

    private static void writeText(DataOutputStream out, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }
}
