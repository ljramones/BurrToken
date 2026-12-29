package org.dynamisengine.burrtoken;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.regex.Pattern;

import static org.dynamisengine.burrtoken.Llama3CharacterClasses.*;
import static org.dynamisengine.burrtoken.TokenizerFailure.Code.*;
import static org.dynamisengine.burrtoken.TokenizerFailure.Unit.*;

/** Immutable CPU tokenizer for byte-level BPE: the qualified Llama 3.1 profile, and the families in
 * {@link TokenizerDefinition} served by the general path.
 *
 * <p>Any number of threads may share one. {@link #encode} keeps nothing between calls. To encode many texts for one
 * owner, {@link #newEncoder()} is faster because it remembers words.
 *
 * <p>{@link PackedEncoder} does the encoding. The scalar implementation adapted from ExpressoInference v0.3.0 stays as
 * the reference. It reports malformed text and serves any definition that the packed layout cannot hold. */
public final class Tokenizer {
    /** The code that encodes ordinary text. All three return the same IDs. */
    public enum EncoderPath { VECTOR, SCALAR, REFERENCE }
    public enum Utf8Path { DIRECT, DECODE_TO_STRING }

    private static final int NORMAL = 1, CONTROL = 3;
    private static final char[] BYTE_CHARS = byteAlphabet();
    private static final int[] CHAR_BYTES = inverseAlphabet();
    private final String[] tokens;
    private final int[] types;
    private final int[] byteIds = new int[256], mergedIds;
    private final int bos, eos, endOfText, endOfMessage, endOfTurn;
    private final Map<String,Integer> tokenIds;
    private final Map<Long,Integer> mergeRanks;
    private final Pattern controls;
    // The controls in the pattern's order, as UTF-8, and their positions by first two bytes, for encodeUtf8.
    private byte[][] controlBytes;
    private int[] controlTokenIds;
    private int[][] controlsByPrefix;

    private final String definitionDigest, schema;
    private final Provenance provenance;
    /** Null for the qualified Llama 3.1 profile. */
    private final GeneralEncoder general;
    private final SentencePieceEncoder spm;
    private final boolean cleanSpaces;
    /** Null when the definition does not fit the packed layout. */
    private final PackedEncoder.Vocabulary vocabulary;
    private final boolean vector;
    private final int bertTemplate, padding;

    /** Load established tokenizer profiles from a local file or unambiguous model directory. */
    public static Tokenizer load(java.nio.file.Path path) throws java.io.IOException {
        return TokenizerFiles.load(path, false, null);
    }

    /** As load(path), requiring an independently trusted definition identity. */
    public static Tokenizer load(java.nio.file.Path path, String expectedDefinitionId) throws java.io.IOException {
        return TokenizerFiles.load(path, false, Objects.requireNonNull(expectedDefinitionId));
    }

    /** Opt in to experimental JSON profiles or cataloged experimental GGUF definitions. */
    public static Tokenizer loadExperimental(java.nio.file.Path path) throws java.io.IOException {
        return TokenizerFiles.load(path, true, null);
    }

    /** Load an experimental profile using a trusted definition pin. */
    public static Tokenizer loadExperimental(java.nio.file.Path path, String expectedDefinitionId) throws java.io.IOException {
        return TokenizerFiles.load(path, true, Objects.requireNonNull(expectedDefinitionId));
    }

    /** The loaded jar's manifest version. A loose class directory can have no version. */
    public static Optional<String> libraryVersion() {
        return Optional.ofNullable(Tokenizer.class.getPackage().getImplementationVersion());
    }

    public String definitionDigest() { return definitionDigest; }

    public static Tokenizer prepare(TokenizerDefinition definition) {
        return prepare(definition, null, null);
    }

    /** Prepare a tokenizer only if its full schema-qualified identity matches the caller's pin. */
    public static Tokenizer prepare(TokenizerDefinition definition, String expectedDefinitionId) {
        if (expectedDefinitionId == null) throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Missing expected identity");
        return prepare(definition, expectedDefinitionId, null);
    }

    /** A null pin skips the identity check. */
    static Tokenizer prepare(TokenizerDefinition definition, String expectedDefinitionId, Provenance provenance) {
        if (definition == null) throw new InvalidArgument(INVALID_DEFINITION, "Missing tokenizer definition");
        Tokenizer tokenizer = new Tokenizer(definition, provenance);
        if (expectedDefinitionId != null && !tokenizer.definitionId().equals(expectedDefinitionId)) {
            throw new InvalidArgument(IDENTITY_MISMATCH, "Tokenizer definition differs from the supplied identity");
        }
        return tokenizer;
    }

    /**
     * Where a definition read from a tokenizer.json came from, kept apart from {@link #definitionId()}.
     *
     * <p>{@code fileSha256} covers the file's exact bytes. {@code declaredSettings} is the truncation and padding the
     * file declares, in canonical form: keys in lexicographic order, no whitespace, an omitted truncation direction
     * as "Right", an omitted pad_to_multiple_of as null, and an absent section as null.
     * {@code declaredSettingsSha256} is the SHA-256 of its UTF-8 bytes. Declared settings are validated and recorded
     * only: encode, count and every other call ignore them, and they never replace the caller's options. Files that
     * differ only in declared settings or formatting share one definition ID and give the same IDs.
     *
     * <p>Experimental, for the JSON WordPiece route.
     *
     * @since 2.2.0
     */
    public record Provenance(String fileSha256, String declaredSettings, String declaredSettingsSha256) { }

    /**
     * The provenance of a definition read from a tokenizer.json, or empty for GGUF files and supplied definitions.
     *
     * @since 2.2.0
     */
    public Optional<Provenance> provenance() { return Optional.ofNullable(provenance); }

    /** Versioned digest of the effective definition. Independent of per-call options. */
    public String definitionId() { return schema + ":" + definitionDigest; }

    private Tokenizer(TokenizerDefinition definition, Provenance provenance) {
        this.provenance = provenance;
        schema = definition.schema();
        bertTemplate = definition.bertTemplate();
        padding = bertTemplate == 0 ? -1 : definition.stops()[0];
        cleanSpaces = definition.cleanSpaces();
        vector = PackedEncoder.vectorModule();
        if (definition.sentencePiece()) {
            tokens = definition.vocabulary();
            types = definition.tokenTypes();
            bos = definition.bos();
            eos = definition.eos();
            spm = new SentencePieceEncoder(definition, tokens, types);
            general = null;
            tokenIds = null;
            endOfText = endOfMessage = endOfTurn = -1;
            mergeRanks = null;
            mergedIds = null;
            controls = null;
            vocabulary = null;
            definitionDigest = definition.identity();
            return;
        }
        spm = null;
        if (definition.profile() != null) {
            general = new GeneralEncoder(definition.profile(), definition.vocabulary(), definition.tokenTypes(), definition.merges(), definition.eos());
            tokens = general.tokens;
            types = general.types;
            tokenIds = general.ids;
            bos = definition.bos();
            eos = definition.eos();
            endOfText = endOfMessage = endOfTurn = -1;
            mergeRanks = null;
            mergedIds = null;
            controls = null;
            definitionDigest = definition.identity();
            // The packed encoder serves a family only with that family's own splitting rules, and only when looking up a
            // whole piece first cannot change an ID.
            var family = definition.profile();
            vocabulary = family.packed < 0 || !general.mergesReachEveryToken() ? null
                    : PackedEncoder.Vocabulary.of(tokens, definition.merges(), id -> general.tokenBytes(id, false), family.packed, true);
            return;
        }
        general = null;
        tokens = definition.vocabulary();
        types = definition.tokenTypes();
        String[] merges = definition.merges();
        int bos = definition.bos();
        int eos = definition.eos();
        tokenIds=HashMap.newHashMap(tokens.length);
        var special=new ArrayList<String>();
        for (int i=0; i<tokens.length; i++) {
            String value=tokens[i];
            if (value.isEmpty() || tokenIds.put(value,i)!=null) throw new InvalidArgument(INVALID_DEFINITION, TOKEN_INDEX, i, "Duplicate vocabulary piece");
            if (types[i] == CONTROL) {
                if (special.size() == 256) throw new InvalidArgument(LIMIT_EXCEEDED, TOKEN_INDEX, i, "Too many controls");
                special.add(value);
            }
            else if (types[i] == NORMAL) {
                for (int j = 0; j < value.length(); j++) {
                    char c = value.charAt(j);
                    if (c >= CHAR_BYTES.length || CHAR_BYTES[c] < 0) {
                        throw new InvalidArgument(INVALID_DEFINITION, TOKEN_INDEX, i, "Malformed byte-level token");
                    }
                }
            } else throw new InvalidArgument(UNSUPPORTED_RULE, TOKEN_INDEX, i, "Unsupported token type");
        }
        this.bos=requiredControl("<|begin_of_text|>"); this.eos=eos;
        endOfText=requiredControl("<|end_of_text|>"); endOfMessage=requiredControl("<|eom_id|>"); endOfTurn=requiredControl("<|eot_id|>");
        // Instruct files end on <|eot_id|>; base files, such as Llama 3.2's, on <|end_of_text|>.
        if (this.bos!=bos || (eos!=endOfTurn && eos!=endOfText && eos!=endOfMessage)) throw new InvalidArgument(INVALID_DEFINITION, "Unexpected Llama 3.1 BOS/EOS metadata");
        for (int b=0; b<256; b++) byteIds[b]=requiredNormal(String.valueOf(BYTE_CHARS[b]));
        mergeRanks=HashMap.newHashMap(merges.length);
        mergedIds=new int[merges.length];
        for (int rank=0; rank<merges.length; rank++) {
            String merge=merges[rank]; int space=merge.indexOf(' ');
            if (space<=0 || space!=merge.lastIndexOf(' ') || space==merge.length()-1) throw new InvalidArgument(INVALID_DEFINITION, MERGE_RANK, rank, "Malformed merge");
            String a=merge.substring(0,space), b=merge.substring(space+1);
            long key=pair(requiredNormal(a),requiredNormal(b));
            if (mergeRanks.put(key,rank)!=null) throw new InvalidArgument(INVALID_DEFINITION, MERGE_RANK, rank, "Duplicate merge");
            mergedIds[rank]=requiredNormal(a+b);
        }
        special.sort(Comparator.comparingInt(String::length).reversed());
        definitionDigest = definition.identity();
        controls=Pattern.compile(String.join("|",special.stream().map(Pattern::quote).toList()));
        controlBytes = new byte[special.size()][];
        controlTokenIds = new int[special.size()];
        var byPrefix = new HashMap<Integer, ArrayList<Integer>>();
        boolean shortControl = false;
        for (int k = 0; k < special.size(); k++) {
            controlBytes[k] = special.get(k).getBytes(StandardCharsets.UTF_8);
            controlTokenIds[k] = tokenIds.get(special.get(k));
            if (controlBytes[k].length < 2) shortControl = true;
            else byPrefix.computeIfAbsent((controlBytes[k][0] & 0xff) << 8 | controlBytes[k][1] & 0xff, x -> new ArrayList<>()).add(k);
        }
        if (!shortControl) {
            controlsByPrefix = new int[1 << 16][];
            byPrefix.forEach((key, list) -> controlsByPrefix[key] = list.stream().mapToInt(Integer::intValue).toArray());
        }
        vocabulary = PackedEncoder.Vocabulary.of(tokens, merges, id -> tokenBytes(id, false));
    }

    boolean supportsSessionPrefix(boolean parseSpecial) {
        if (spm != null) return false;
        if (general != null) return general.supportsSessionPrefix(parseSpecial);
        if (parseSpecial) {
            for (int id : controlTokenIds)
                if (tokens[id].indexOf(' ') >= 0 || tokens[id].indexOf('\n') >= 0) return false;
        }
        return true;
    }

    /** Whether decoding tidies spaces before punctuation. */
    boolean cleanSpaces() { return cleanSpaces; }

    /** Which code encodes ordinary text here. VECTOR needs the JVM option --add-modules jdk.incubator.vector. */
    public EncoderPath encoderPath() {
        return vocabulary == null ? EncoderPath.REFERENCE : vector ? EncoderPath.VECTOR : EncoderPath.SCALAR;
    }

    /** Input handling for encodeUtf8 and countUtf8. Independent of the subsequent merge path. */
    public Utf8Path utf8Path(EncodeOptions options) {
        Objects.requireNonNull(options);
        return vocabulary != null && (general != null || !options.parseSpecial() || controlsByPrefix != null)
                ? Utf8Path.DIRECT : Utf8Path.DECODE_TO_STRING;
    }

    /** Split individual source documents into independently budgeted, overlapping ranges. */
    public TokenChunker chunker(int maxTokens, int overlapTokens, TokenChunker.Boundary boundary,
                                EncodeOptions options) {
        return new TokenChunker(this, maxTokens, overlapTokens, boundary, options);
    }

    // A cut inside a recognized literal would change the meaning of the two fragments.
    String activeLiteral(int id, boolean parseSpecial) {
        int type = types[id];
        return type == 4 || parseSpecial && (type == CONTROL || type == 2) ? tokens[id] : null;
    }

    /**
     * Fixed-width BERT model inputs: IDs, attention mask, token type IDs, unpadded length and truncation flag. Available
     * for an experimental {@code tokenizer.json} WordPiece definition whose {@code post_processor} is the validated BERT
     * template; any other tokenizer refuses with {@link TokenizerFailure.Code#UNSUPPORTED_RULE}. Encoding is unchanged.
     *
     * @since 2.2.0
     */
    public ModelInputs modelInputs() {
        if (bertTemplate == 0)
            throw new InvalidArgument(UNSUPPORTED_RULE, "Model inputs need the validated BERT template of a tokenizer.json "
                    + "WordPiece definition; " + schema + " has none");
        return new ModelInputs(this, bos, eos, padding, bertTemplate == 2);
    }

    /** Ordered batches of independent documents using the calling thread. */
    public TokenBatch batch() { return batch(1); }

    /** Ordered batches with at most the requested number of workers per call. */
    public TokenBatch batch(int parallelism) { return new TokenBatch(this, parallelism); }

    TokenEncoder newBatchEncoder() {
        // Limit each short-lived worker to 4,096 recent short pieces (128 KiB).
        return new TokenEncoder(this, vocabulary, null, vector, 12);
    }

    /** An encoder for one owner that remembers words between calls. Read its warning about text before reusing it. */
    public TokenEncoder newEncoder() { return new TokenEncoder(this, vocabulary, null, vector); }

    /** The same, also sharing words with the other encoders of one trusted job. */
    public TokenEncoder newEncoder(WordTable words) {
        if (words == null) throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Missing word table");
        return new TokenEncoder(this, vocabulary, words, vector);
    }

    /** A table of words for {@link #newEncoder(WordTable)}, using at most this much memory. 40 MB suits large corpora. */
    public WordTable newWordTable(int megabytes) { return new WordTable(vocabulary, megabytes); }

    private int requiredControl(String text) {
        Integer id=tokenIds.get(text);
        if (id==null || types[id]!=CONTROL) throw new InvalidArgument(INVALID_DEFINITION, "Missing required control token");
        return id;
    }
    private int requiredNormal(String text) {
        Integer id=tokenIds.get(text);
        if (id==null || types[id]!=NORMAL) throw new InvalidArgument(INVALID_DEFINITION, "Unresolved byte-level vocabulary component");
        return id;
    }

    public int bosTokenId() { return bos; }
    public int eosTokenId() { return eos; }
    public int vocabularySize() { return tokens.length; }
    public boolean isEndOfGeneration(int token) {
        if (token < 0 || token >= tokens.length) throw new UnknownId(0);
        if (spm != null) return spm.isStop(token);
        if (general != null) return general.endOfGeneration.contains(token);
        return token==endOfText || token==endOfMessage || token==endOfTurn;
    }

    /**
     * Encode Unicode scalar text. A requested BOS is prepended even if the text starts with a literal BOS. Nothing from
     * the text is kept after the call.
     */
    public int[] encode(String text, EncodeOptions options) {
        int length = text == null ? 0 : text.length();
        return encode(vocabulary == null ? null : new PackedEncoder(vocabulary, null, recentBits(length), vector),
                text, options);
    }

    /** Same result as encode(text, options).length, without constructing the final ID array on packed paths. */
    public int count(String text, EncodeOptions options) {
        int length = text == null ? 0 : text.length();
        return count(vocabulary == null ? null : new PackedEncoder(vocabulary, null, recentBits(length), vector),
                text, options);
    }

    /**
     * Encode, recognizing only the listed control spellings: any other control spelling stays ordinary text. Requires
     * {@code options.parseSpecial()}. Every listed spelling must be a control of this tokenizer; an empty set parses
     * none. User-defined tokens are recognized as usual. Recognized spellings are matched longest first, then by lower
     * ID, as with full control parsing, and text never merges across them. Listing every control gives exactly
     * {@link #encode(String, EncodeOptions)}. Available for byte-level BPE tokenizers; others refuse with
     * {@link TokenizerFailure.Code#INCOMPATIBLE_OPTIONS}.
     *
     * @since 2.1.0
     */
    public int[] encode(String text, EncodeOptions options, java.util.Set<String> special) {
        return encodeSpecial(text, options, special);
    }

    /** Same result as encode(text, options, special).length. @since 2.1.0 */
    public int count(String text, EncodeOptions options, java.util.Set<String> special) {
        return encodeSpecial(text, options, special).length;
    }

    /** encode(text, options, special) for strict UTF-8, reporting failures in UTF8_INDEX. @since 2.1.0 */
    public int[] encodeUtf8(byte[] input, int offset, int length, EncodeOptions options, java.util.Set<String> special) {
        return encodeSpecialUtf8(input, offset, length, options, special);
    }

    /** Same result as encodeUtf8(input, offset, length, options, special).length. @since 2.1.0 */
    public int countUtf8(byte[] input, int offset, int length, EncodeOptions options, java.util.Set<String> special) {
        return encodeSpecialUtf8(input, offset, length, options, special).length;
    }

    private int[] encodeSpecialUtf8(byte[] input, int offset, int length, EncodeOptions options, java.util.Set<String> special) {
        if (input == null) throw new InvalidArgument(MALFORMED_INPUT, "Missing input text");
        Objects.checkFromIndexSize(offset, length, input.length);
        String text = strictText(input, offset, length);
        try {
            return encodeSpecial(text, options, special);
        } catch (InvalidArgument failure) {
            throw bytePosition(text, failure);
        }
    }

    // Literals recognized under full control parsing, by spelling: controls, unknown tokens and user-defined tokens.
    private volatile Map<String, Integer> literals;

    private Map<String, Integer> literals() {
        var known = literals;
        if (known == null) {
            known = new HashMap<>();
            for (int id = 0; id < tokens.length; id++) if (activeLiteral(id, true) != null) known.put(tokens[id], id);
            literals = known;
        }
        return known;
    }

    private int[] encodeSpecial(String text, EncodeOptions options, java.util.Set<String> special) {
        if (options == null) throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Missing encode options");
        if (text == null) throw new InvalidArgument(MALFORMED_INPUT, "Missing input text");
        if (special == null) throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Missing control spellings");
        if (spm != null) throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Control subsets need a byte-level BPE tokenizer");
        if (!options.parseSpecial()) throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Control subsets need parseSpecial");
        var known = literals();
        var chosen = new ArrayList<Integer>();
        int controls = 0;
        for (var entry : known.entrySet()) {
            boolean always = types[entry.getValue()] == 4;
            if (!always) controls++;
            if (always || special.contains(entry.getKey())) chosen.add(entry.getValue());
        }
        int listed = 0;
        for (String spelling : special) {
            Integer id = spelling == null ? null : known.get(spelling);
            if (id == null || types[id] == 4) throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Not a control of this tokenizer");
            listed++;
        }
        if (listed == controls) {
            return encode(text, options);
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isHighSurrogate(c) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) i++;
            else if (Character.isSurrogate(c)) throw new InvalidArgument(MALFORMED_INPUT, UTF16_INDEX, i, "Unpaired UTF-16 surrogate");
        }
        if (options.addBos() && bos < 0) throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Missing BOS");
        // The same priority full control parsing uses: longest UTF-8 spelling first, then lower ID. A later spelling
        // cannot consume an earlier match.
        chosen.sort((x, y) -> {
            int length = Integer.compare(tokens[y].getBytes(StandardCharsets.UTF_8).length, tokens[x].getBytes(StandardCharsets.UTF_8).length);
            return length != 0 ? length : Integer.compare(x, y);
        });
        var fragments = new ArrayList<int[]>();
        if (!text.isEmpty()) fragments.add(new int[] {0, text.length(), -1});
        for (int id : chosen) {
            String name = tokens[id];
            var next = new ArrayList<int[]>(fragments.size() + 4);
            for (int[] f : fragments) {
                if (f[2] >= 0) { next.add(f); continue; }
                int from = f[0], at;
                while ((at = text.indexOf(name, from, f[1])) >= 0) {
                    if (at > from) next.add(new int[] {from, at, -1});
                    next.add(new int[] {at, at + name.length(), id});
                    from = at + name.length();
                }
                if (from < f[1]) next.add(new int[] {from, f[1], -1});
            }
            fragments = next;
        }
        var out = java.util.stream.IntStream.builder();
        if (options.addBos()) out.add(bos);
        var plain = new EncodeOptions(false, false, options.skipMissingBytes());
        for (int[] f : fragments) {
            if (f[2] >= 0) { out.add(f[2]); continue; }
            try {
                for (int id : encode(text.substring(f[0], f[1]), plain)) out.add(id);
            } catch (InvalidArgument failure) {
                if (failure.unit() != UTF16_INDEX) throw failure;
                throw new InvalidArgument(failure.code(), UTF16_INDEX, failure.position() + f[0], failure.getMessage());
            }
        }
        return out.build().toArray();
    }

    /** Room for one short piece per 64 characters, from 16 to 8,192. Only pieces that are not one token need it. */
    private static int recentBits(int length) {
        return Math.clamp(32 - Integer.numberOfLeadingZeros(length >>> 6), 4, 13);
    }

    /**
     * Encode {@code length} bytes of UTF-8 text starting at {@code offset}. The IDs are exactly those {@link #encode}
     * returns for the same text decoded as a String, under every option. Malformed UTF-8 (RFC 3629) is refused with
     * {@link TokenizerFailure.Code#MALFORMED_INPUT} and the index of the first bad byte, counted from {@code offset} in
     * {@link TokenizerFailure.Unit#UTF8_INDEX}; it is never replaced. Any other failure reports its place in the same
     * unit. The caller's array is neither changed nor referenced after the call. Each call has its own scratch space,
     * which is dropped, not zeroed, when it returns: use a {@link TokenEncoder} and {@link TokenEncoder#clear} to zero it.
     *
     * <p>Packed Llama, GPT-2, SmolLM2, GGUF Qwen2 and GPT-OSS can encode directly. See {@link #utf8Path} for the active path.
     *
     * @throws IndexOutOfBoundsException if {@code offset} and {@code length} do not lie within {@code input}
     * @since 1.1.0
     */
    public int[] encodeUtf8(byte[] input, int offset, int length, EncodeOptions options) {
        return encodeUtf8(vocabulary == null ? null : new PackedEncoder(vocabulary, null, recentBits(Math.max(0, length)), vector),
                input, offset, length, options);
    }

    /** Equivalent to encodeUtf8(input, offset, length, options).length, including slice-relative errors. */
    public int countUtf8(byte[] input, int offset, int length, EncodeOptions options) {
        return countUtf8(vocabulary == null ? null : new PackedEncoder(vocabulary, null, recentBits(Math.max(0, length)), vector),
                input, offset, length, options);
    }

    int countUtf8(PackedEncoder encoder, byte[] input, int offset, int length, EncodeOptions options) {
        String text = prepareUtf8(encoder, input, offset, length, options);
        if (text == null) return encoder.count();
        try {
            return count(encoder, text, options);
        } catch (InvalidArgument failure) {
            throw bytePosition(text, failure);
        }
    }

    int[] encodeUtf8(PackedEncoder encoder, byte[] input, int offset, int length, EncodeOptions options) {
        String text = prepareUtf8(encoder, input, offset, length, options);
        if (text == null) return encoder.result();
        try {
            return encode(encoder, text, options);
        } catch (InvalidArgument failure) {
            throw bytePosition(text, failure);
        }
    }

    private static InvalidArgument bytePosition(String text, InvalidArgument failure) {
        if (failure.unit() != UTF16_INDEX) return failure;
        int at = text.substring(0, (int) failure.position()).getBytes(StandardCharsets.UTF_8).length;
        return new InvalidArgument(failure.code(), UTF8_INDEX, at, failure.getMessage());
    }

    /** Returns decoded fallback text, or null when the packed encoder has consumed the slice. */
    private String prepareUtf8(PackedEncoder encoder, byte[] input, int offset, int length, EncodeOptions options) {
        if (options == null) throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Missing encode options");
        if (input == null) throw new InvalidArgument(MALFORMED_INPUT, "Missing input text");
        Objects.checkFromIndexSize(offset, length, input.length);
        if (encoder == null || utf8Path(options) == Utf8Path.DECODE_TO_STRING) {
            return strictText(input, offset, length);
        }
        if (general != null) {
            general.encodeUtf8(encoder, input, offset, length, bos, options);
            return null;
        }
        encoder.begin();
        if (options.addBos()) encoder.append(bos);
        int start = offset, end = offset + length;
        if (options.parseSpecial()) {
            for (int i = offset; i + 1 < end; ) {
                int[] candidates = controlsByPrefix[(input[i] & 0xff) << 8 | input[i + 1] & 0xff];
                int found = -1;
                if (candidates != null) {
                    for (int k : candidates) {
                        byte[] c = controlBytes[k];
                        if (c.length <= end - i && Arrays.equals(input, i, i + c.length, c, 0, c.length)) {
                            found = k;
                            break;
                        }
                    }
                }
                if (found < 0) {
                    i++;
                    continue;
                }
                malformedAt(encoder.appendUtf8(input, start, i - start), offset);
                encoder.append(controlTokenIds[found]);
                i += controlBytes[found].length;
                start = i;
            }
        }
        malformedAt(encoder.appendUtf8(input, start, end - start), offset);
        return null;
    }

    static void malformedAt(int at, int offset) {
        if (at >= 0) throw new InvalidArgument(MALFORMED_INPUT, UTF8_INDEX, at - offset, "Text is not valid UTF-8");
    }

    /** Decode strictly: malformed UTF-8 is refused at the start of its sequence, never replaced. */
    static String strictText(byte[] input, int offset, int length) {
        ByteBuffer bytes = ByteBuffer.wrap(input, offset, length);
        var decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
        CharBuffer chars = CharBuffer.allocate(length);
        var result = decoder.decode(bytes, chars, true);
        if (result.isError()) {
            throw new InvalidArgument(MALFORMED_INPUT, UTF8_INDEX, bytes.position() - offset, "Text is not valid UTF-8");
        }
        decoder.flush(chars);
        return chars.flip().toString();
    }

    /** Encode with the given packed encoder, or with the reference when it is null. */
    int[] encode(PackedEncoder encoder, String text, EncodeOptions options) {
        if (options == null) throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Missing encode options");
        if (text == null) throw new InvalidArgument(MALFORMED_INPUT, "Missing input text");
        if (spm != null) return spm.encode(text, options);
        if (general != null) return general.encode(text, bos, options, encoder);
        return encoder != null && fill(encoder, text, options) ? encoder.result() : encodeReference(text, options);
    }

    int count(PackedEncoder encoder, String text, EncodeOptions options) {
        if (options == null) throw new InvalidArgument(INCOMPATIBLE_OPTIONS, "Missing encode options");
        if (text == null) throw new InvalidArgument(MALFORMED_INPUT, "Missing input text");
        if (spm != null) return spm.count(text, options);
        if (general != null) return general.count(text, bos, options, encoder);
        return encoder != null && fill(encoder, text, options) ? encoder.count() : encodeReference(text, options).length;
    }

    private boolean fill(PackedEncoder encoder, String text, EncodeOptions options) {
        encoder.begin();
        if (options.addBos()) encoder.append(bos);
        int start = 0;
        boolean valid = true;
        if (options.parseSpecial()) {
            var matcher = controls.matcher(text);
            while (valid && matcher.find()) {
                valid = encoder.append(text.substring(start, matcher.start()));
                encoder.append(tokenIds.get(matcher.group()));
                start = matcher.end();
            }
        }
        valid = valid && encoder.append(text.substring(start));
        // The reference reports where malformed text is in the complete input.
        return valid;
    }

    /** The original scalar implementation, kept to check the others. */
    int[] encodeReference(String text, EncodeOptions options) {
        if (spm != null) return spm.encode(text, options);
        if (general != null) return general.encode(text, bos, options);
        var output=new ArrayList<Integer>();
        if (options.addBos()) output.add(bos);
        int start=0;
        if (options.parseSpecial()) {
            var matcher=controls.matcher(text);
            while (matcher.find()) {
                ordinary(text,start,matcher.start(),output);
                output.add(tokenIds.get(matcher.group()));
                start=matcher.end();
            }
        }
        ordinary(text,start,text.length(),output);
        return output.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Raw bytes for a vocabulary item. A token may contain just part of a UTF-8 code point. */
    public byte[] tokenBytes(int token, boolean renderSpecial) {
        return tokenBytesAt(token, renderSpecial, 0);
    }

    byte[] tokenBytesAt(int token, boolean renderSpecial, long position) {
        if (token < 0 || token >= tokens.length) throw new UnknownId(position);
        if (spm != null) return spm.tokenBytes(token, renderSpecial);
        if (general != null) return general.tokenBytes(token, renderSpecial);
        String piece=tokens[token];
        if (types[token]==CONTROL) return renderSpecial ? piece.getBytes(StandardCharsets.UTF_8) : new byte[0];
        byte[] bytes=new byte[piece.length()];
        for (int j=0; j<bytes.length; j++) {
            char c=piece.charAt(j);
            if (c>=CHAR_BYTES.length || CHAR_BYTES[c]<0) throw new InvalidArgument(INVALID_DEFINITION, "Malformed byte-level token "+token);
            bytes[j]=(byte)CHAR_BYTES[c];
        }
        return bytes;
    }

    /** Create a request-local decoder for IDs that the caller has committed. */
    public StreamDecoder newDecoder(boolean renderSpecial) {
        return new StreamDecoder(this, renderSpecial);
    }

    boolean addsSpacePrefix() { return spm != null && spm.addsPrefix(); }

    void writeDecoded(ByteArrayOutputStream out, int id, boolean renderSpecial, long index) {
        byte[] piece = tokenBytesAt(id, renderSpecial, index);
        int skip = index == 0 && addsSpacePrefix() && piece.length > 0 && piece[0] == ' ' ? 1 : 0;
        out.write(piece, skip, piece.length - skip);
    }

    /** Decode with the checkpoint's native punctuation/contraction cleanup. Incomplete UTF-8 is replaced with U+FFFD. Use tokenBytes for verbatim output. */
    public String decode(int[] ids, boolean renderSpecial) {
        var bytes=new ByteArrayOutputStream();
        if (ids == null) throw new InvalidArgument(MALFORMED_INPUT, "Missing token sequence");
        for (int i = 0; i < ids.length; i++) writeDecoded(bytes, ids[i], renderSpecial, i);
        if (!cleanSpaces) return bytes.toString(StandardCharsets.UTF_8);
        return bytes.toString(StandardCharsets.UTF_8)
                .replace(" .",".").replace(" ?","?").replace(" !","!").replace(" ,",",")
                .replace(" ' ","'").replace(" 'm","'m").replace(" 's","'s").replace(" 've","'ve").replace(" 're","'re");
    }

    private void ordinary(String text, int first, int last, ArrayList<Integer> output) {
        if (first==last) return;
        int[] cps=text.substring(first,last).codePoints().toArray();
        int[] kinds=new int[cps.length];
        for (int i=0; i<cps.length; i++) {
            if (cps[i] >= 0xd800 && cps[i] <= 0xdfff) {
                int index = text.offsetByCodePoints(first, i);
                throw new InvalidArgument(MALFORMED_INPUT, UTF16_INDEX, index, "Unpaired UTF-16 surrogate");
            }
            kinds[i]=Llama3CharacterClasses.of(cps[i]);
        }
        int offset=first;
        for (int i=0; i<cps.length;) {
            int end=pieceEnd(cps,kinds,i);
            int next=offset;
            for (int j=i; j<end; j++) next+=Character.charCount(cps[j]);
            encodePiece(text.substring(offset,next).getBytes(StandardCharsets.UTF_8),output);
            i=end;offset=next;
        }
    }

    private static int pieceEnd(int[] cp, int[] kind, int i) {
        int n=cp.length;
        if (cp[i]=='\'' && i+1<n) {
            int c=cp[i+1]|32;
            if (c=='s'||c=='t'||c=='m'||c=='d') return i+2;
            if (i+2<n) {
                int next=cp[i+2]|32;
                if ((c=='r'&&next=='e')||(c=='v'&&next=='e')||(c=='l'&&next=='l')) return i+3;
            }
        }
        int end=i;
        if (kind[i]==LETTER || (cp[i]!='\r' && cp[i]!='\n' && kind[i]!=NUMBER && i+1<n && kind[i+1]==LETTER)) {
            end=i+1;
            while (end<n && kind[end]==LETTER) end++;
            return end;
        }
        if (kind[i]==NUMBER) {
            end=i+1;
            while (end<n && end-i<3 && kind[end]==NUMBER) end++;
            return end;
        }
        if (kind[i]==OTHER || (cp[i]==' ' && i+1<n && kind[i+1]==OTHER)) {
            end=i+1;
            while (end<n && kind[end]==OTHER) end++;
            while (end<n && (cp[end]=='\r' || cp[end]=='\n')) end++;
            return end;
        }
        int afterNewline=-1;
        while (end<n && kind[end]==SPACE) {
            if (cp[end]=='\n'||cp[end]=='\r') afterNewline=end+1;
            end++;
        }
        if (afterNewline>=0) return afterNewline;
        return end<n && end>i+1 ? end-1 : end;
    }

    private void encodePiece(byte[] bytes, ArrayList<Integer> output) {
        char[] glyphs=new char[bytes.length];
        for (int i=0; i<bytes.length; i++) glyphs[i]=BYTE_CHARS[bytes[i]&255];
        Integer exact=tokenIds.get(new String(glyphs));
        if (exact!=null && types[exact]==NORMAL) { output.add(exact); return; }

        int n=bytes.length;
        int[] ids=new int[n], previous=new int[n], next=new int[n];
        var pairs=new PriorityQueue<Merge>();
        for (int i=0; i<n; i++) {
            ids[i]=byteIds[bytes[i]&255]; previous[i]=i-1; next[i]=i==n-1 ? -1 : i+1;
        }
        for (int i=0; i<n-1; i++) offer(i,i+1,ids,pairs);
        while (!pairs.isEmpty()) {
            Merge m=pairs.remove();
            int l=m.left(),r=m.right();
            if (next[l]!=r || ids[l]!=m.leftId() || ids[r]!=m.rightId()) continue;
            ids[l]=mergedIds[m.rank()]; ids[r]=-1; next[l]=next[r];
            if (next[l]>=0) previous[next[l]]=l;
            offer(previous[l],l,ids,pairs);offer(l,next[l],ids,pairs);
        }
        for (int i=0; i>=0; i=next[i]) output.add(ids[i]);
    }

    private record Merge(int rank, int left, int right, int leftId, int rightId) implements Comparable<Merge> {
        public int compareTo(Merge other) {
            int result=Integer.compare(rank,other.rank);
            return result==0 ? Integer.compare(left,other.left) : result;
        }
    }

    private void offer(int left, int right, int[] ids, PriorityQueue<Merge> queue) {
        if (left<0 || right<0) return;
        Integer rank=mergeRanks.get(pair(ids[left],ids[right]));
        if (rank!=null) queue.add(new Merge(rank,left,right,ids[left],ids[right]));
    }
    private static long pair(int left, int right) { return (long)left << 32 | Integer.toUnsignedLong(right); }

    private static char[] byteAlphabet() {
        char[] result=new char[256];
        int extra=256;
        for (int b=0; b<256; b++) {
            boolean printed=(b>=33 && b<=126) || (b>=161 && b<=172) || b>=174;
            result[b]=(char)(printed ? b : extra++);
        }
        return result;
    }
    private static int[] inverseAlphabet() {
        int[] result=new int[512]; Arrays.fill(result,-1);
        for (int i=0; i<256; i++) result[BYTE_CHARS[i]]=i;
        return result;
    }
}
