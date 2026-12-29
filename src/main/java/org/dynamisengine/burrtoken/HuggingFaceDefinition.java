package org.dynamisengine.burrtoken;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.dynamisengine.burrtoken.TokenizerJson.check;

/** Import recognized tokenizer pipelines only. Never execute regexes supplied by a file. */
final class HuggingFaceDefinition {
    /** Top-level keys a tokenizer.json may contain. Any other key is refused by name. */
    private static final Set<String> TOP = Set.of("version", "model", "added_tokens", "normalizer", "pre_tokenizer",
            "decoder", "truncation", "padding", "post_processor", "role_to_token", "piece_normalizer");
    /** Canonical declared settings of a file that declares neither truncation nor padding. */
    static final String NO_SETTINGS = "{\"padding\":null,\"truncation\":null}";
    private static final int SETTING_LIMIT = 1 << 20;
    private static final String LLAMA = "(?i:'s|'t|'re|'ve|'m|'ll|'d)|[^\\r\\n\\p{L}\\p{N}]?\\p{L}+|\\p{N}{1,3}|"
            + " ?[^\\s\\p{L}\\p{N}]+[\\r\\n]*|\\s*[\\r\\n]+|\\s+(?!\\S)|\\s+";
    private final String[] tokens;
    private final int[] types;
    private final float[] scores;
    private final List<String> names;
    private String settings = NO_SETTINGS;

    /** A definition read from a file, with the file's provenance. */
    record Loaded(TokenizerDefinition definition, Tokenizer.Provenance provenance) { }

    static Loaded read(Path path, boolean experimental) throws IOException {
        var parsed = TokenizerJson.readSource(path);
        var root = object(parsed.value());
        for (String key : new java.util.TreeSet<>(root.keySet()))
            check(TOP.contains(key), TokenizerJson.key("", key), "unknown key");
        check("1.0".equals(root.get("version")) || "2.0".equals(root.get("version")));
        for (String key : List.of("role_to_token", "piece_normalizer"))
            check(root.get(key) == null, key, "not supported");
        var model = object(root.get("model"));
        String type = string(model.get("type"));
        check(type.equals("BPE") || experimental && (type.equals("WordPiece") || type.equals("Unigram")));
        if (!type.equals("WordPiece")) {
            for (String key : List.of("truncation", "padding"))
                check(root.get(key) == null, key, "declared model-input settings are accepted only by experimental WordPiece");
        }
        var vocab = new HuggingFaceDefinition(model, list(root.getOrDefault("added_tokens", List.of())));
        var definition = vocab.definition(root, model, type, experimental);
        byte[] settings = vocab.settings.getBytes(StandardCharsets.UTF_8);
        return new Loaded(definition, new Tokenizer.Provenance(parsed.sha256(), vocab.settings, TokenizerJson.sha256(settings)));
    }

    private TokenizerDefinition definition(Map<String, Object> root, Map<String, Object> model, String type,
                                           boolean experimental) throws IOException {
        var decoder = object(root.get("decoder"));
        if (experimental && type.equals("BPE") && Boolean.TRUE.equals(model.get("byte_fallback")))
            return gemma(root, model, decoder);
        var pre = object(root.get("pre_tokenizer"));
        if (type.equals("WordPiece")) return wordPiece(root, model, pre, decoder);
        if (type.equals("Unigram")) {
            check(root.get("normalizer") == null);
            return unigram(root, model, pre, decoder);
        }
        return bpe(root, model, pre, decoder, experimental);
    }

    private HuggingFaceDefinition(Map<String, Object> model, List<?> added) throws IOException {
        boolean unigram = "Unigram".equals(model.get("type"));
        Object vocab = model.get("vocab");
        int size = unigram ? list(vocab).size() : object(vocab).size();
        check(size > 0 && added.size() <= 4096);
        int total = size;
        for (Object item : added) total = Math.max(total, id(object(item).get("id")) + 1);
        check(total <= size + added.size());
        tokens = new String[total];
        types = new int[total];
        Arrays.fill(types, 1);
        scores = unigram ? new float[total] : null;
        if (unigram) {
            check(total == size);
            int index = 0;
            for (Object row : list(vocab)) {
                var pair = list(row);
                check(pair.size() == 2 && pair.get(1) instanceof Number);
                tokens[index] = string(pair.get(0));
                scores[index++] = ((Number) pair.get(1)).floatValue();
            }
        } else {
            for (var entry : object(vocab).entrySet()) {
                int index = id(entry.getValue());
                check(index < size && tokens[index] == null);
                tokens[index] = entry.getKey();
            }
        }
        for (Object item : added) {
            var token = object(item);
            keys(token, "id", "content", "special", "single_word", "normalized", "lstrip", "rstrip");
            for (String flag : List.of("single_word", "normalized", "lstrip", "rstrip"))
                check(Boolean.FALSE.equals(token.get(flag)));
            check(Boolean.TRUE.equals(token.get("special")));
            int index = id(token.get("id"));
            String content = string(token.get("content"));
            check(types[index] == 1 && (tokens[index] == null || tokens[index].equals(content)));
            tokens[index] = content;
            types[index] = 3;
        }
        names = Arrays.asList(tokens);
        check(!names.contains(null));
    }

    private TokenizerDefinition bpe(Map<String, Object> root, Map<String, Object> model,
                                    Map<String, Object> pre, Map<String, Object> decoder,
                                    boolean experimental) throws IOException {
        keys(model, "type", "vocab", "merges", "dropout", "unk_token", "continuing_subword_prefix",
                "end_of_word_suffix", "fuse_unk", "byte_fallback", "ignore_merges");
        for (String key : List.of("dropout", "unk_token", "continuing_subword_prefix", "end_of_word_suffix"))
            check(model.get(key) == null);
        check(off(model, "byte_fallback") && off(model, "fuse_unk"));
        check("ByteLevel".equals(decoder.get("type")));
        keys(decoder, "type", "trim_offsets", "add_prefix_space", "use_regex");
        boolean sequence = "Sequence".equals(pre.get("type"));
        boolean qwen = false, tekken = false;
        if (sequence) {
            keys(pre, "type", "pretokenizers");
            var stages = list(pre.get("pretokenizers"));
            check(stages.size() == 2);
            String regex = string(object(object(stages.getFirst()).get("pattern")).get("Regex"));
            qwen = Profile.QWEN_JSON.equals(regex);
            tekken = Profile.TEKKEN_JSON.equals(regex);
            check(qwen || tekken || LLAMA.equals(regex));
            check(Map.of("type", "Split", "pattern", Map.of("Regex", regex),
                    "behavior", "Isolated", "invert", false).equals(stages.getFirst()));
            pre = object(stages.getLast());
        }
        boolean llama = sequence && !qwen && !tekken;
        check(experimental == tekken);
        check(qwen || tekken || root.get("normalizer") == null);
        keys(pre, "type", "trim_offsets", "add_prefix_space", "use_regex");
        check("ByteLevel".equals(pre.get("type")) && Boolean.FALSE.equals(pre.get("add_prefix_space"))
                && Boolean.valueOf(!sequence).equals(pre.getOrDefault("use_regex", true)));
        Object whole = model.getOrDefault("ignore_merges", false);
        check(whole instanceof Boolean && (tekken || whole.equals(llama)));
        var merges = merges(model);
        if (llama) {
            int bos = control("<|begin_of_text|>");
            checkTemplate(root, "<|begin_of_text|>", bos);
            return new TokenizerDefinition("gpt2", "llama-bpe", Map.of(), tokens, types, merges,
                    bos, control("<|end_of_text|>"));
        }
        if (tekken && root.get("post_processor") != null
                && "TemplateProcessing".equals(object(root.get("post_processor")).get("type"))) {
            checkTemplate(root, "<s>", control("<s>"));
        } else if (root.get("post_processor") != null) {
            var post = object(root.get("post_processor"));
            check("ByteLevel".equals(post.get("type")));
            keys(post, "type", "trim_offsets", "add_prefix_space", "use_regex");
        }
        if (qwen || tekken) {
            var profile = Profile.json(tekken, (boolean) whole, normalization(root.get("normalizer")));
            int bos = control(tekken ? "<s>" : "<|endoftext|>");
            int eos = tekken ? control("</s>") : names.contains("<|im_end|>") ? control("<|im_end|>") : bos;
            return TokenizerDefinition.jsonBpe(profile, tokens, types, merges, bos, eos);
        }
        int end = names.contains("<|endoftext|>") ? control("<|endoftext|>") : -1;
        return TokenizerDefinition.jsonBpe(Profile.JSON_GPT2, tokens, types, merges, end, end);
    }

    private static java.text.Normalizer.Form normalization(Object normalizer) throws IOException {
        if (normalizer == null) return null;
        for (var form : java.text.Normalizer.Form.values())
            if (Map.of("type", form.name()).equals(normalizer)) return form;
        throw new IOException("Unsupported tokenizer normalization");
    }

    private TokenizerDefinition gemma(Map<String, Object> root, Map<String, Object> model,
                                      Map<String, Object> decoder) throws IOException {
        keys(model, "type", "vocab", "merges", "dropout", "unk_token", "continuing_subword_prefix",
                "end_of_word_suffix", "fuse_unk", "byte_fallback", "ignore_merges");
        check(model.get("dropout") == null && model.get("continuing_subword_prefix") == null
                && model.get("end_of_word_suffix") == null && off(model, "ignore_merges")
                && "<unk>".equals(model.get("unk_token")) && model.getOrDefault("fuse_unk", false) instanceof Boolean);
        control("<unk>");
        check(root.get("pre_tokenizer") == null);
        check(Map.of("type", "Replace", "pattern", Map.of("String", " "), "content", "▁").equals(root.get("normalizer")));
        check(Map.of("type", "Sequence", "decoders", List.of(
                Map.of("type", "Replace", "pattern", Map.of("String", "▁"), "content", " "),
                Map.of("type", "ByteFallback"), Map.of("type", "Fuse"))).equals(decoder));
        int bos = control("<bos>");
        checkTemplate(root, "<bos>", bos);
        var fallback = java.util.regex.Pattern.compile("<0x[0-9A-F]{2}>");
        for (int i = 0; i < tokens.length; i++) {
            if (tokens[i].length() == 6 && fallback.matcher(tokens[i]).matches()) {
                check(types[i] == 1);
                types[i] = 6;
            }
        }
        return TokenizerDefinition.jsonGemma(tokens, types, merges(model), bos, control("<eos>"));
    }

    private static String[] merges(Map<String, Object> model) throws IOException {
        var rules = list(model.get("merges"));
        check(rules.size() <= 1_000_000);
        var merges = new String[rules.size()];
        for (int i = 0; i < merges.length; i++) {
            Object rule = rules.get(i);
            if (rule instanceof String raw) {
                merges[i] = raw;
            } else {
                var pair = list(rule);
                check(pair.size() == 2);
                merges[i] = string(pair.get(0)) + " " + string(pair.get(1));
            }
            check(merges[i].indexOf(' ') > 0 && merges[i].indexOf(' ') == merges[i].lastIndexOf(' '));
        }
        return merges;
    }

    private static void checkTemplate(Map<String, Object> root, String name, int bos) throws IOException {
        if (root.get("post_processor") == null) return;
        var post = object(root.get("post_processor"));
        keys(post, "type", "single", "pair", "special_tokens");
        check("TemplateProcessing".equals(post.get("type")));
        check(List.of(Map.of("SpecialToken", Map.of("id", name, "type_id", 0)),
                Map.of("Sequence", Map.of("id", "A", "type_id", 0))).equals(post.get("single")));
        check(Map.of(name, Map.of("id", name, "ids", List.of(bos), "tokens", List.of(name)))
                .equals(post.get("special_tokens")));
    }

    private TokenizerDefinition wordPiece(Map<String, Object> root, Map<String, Object> model,
                                          Map<String, Object> pre, Map<String, Object> decoder) throws IOException {
        keys(model, "type", "unk_token", "vocab", "continuing_subword_prefix", "max_input_chars_per_word");
        var normal = object(root.get("normalizer"));
        keys(normal, "type", "clean_text", "handle_chinese_chars", "lowercase", "strip_accents");
        check("BertNormalizer".equals(normal.get("type")) && Boolean.TRUE.equals(normal.get("clean_text"))
                && Boolean.TRUE.equals(normal.get("lowercase")) && Boolean.TRUE.equals(normal.get("handle_chinese_chars"))
                && (normal.get("strip_accents") == null || Boolean.TRUE.equals(normal.get("strip_accents"))));
        check(Map.of("type", "BertPreTokenizer").equals(pre));
        check(Map.of("type", "WordPiece", "prefix", "##", "cleanup", true).equals(decoder));
        check("##".equals(model.get("continuing_subword_prefix"))
                && Integer.valueOf(100).equals(model.get("max_input_chars_per_word")));
        int cls = control("[CLS]"), sep = control("[SEP]"), unknown = control(string(model.get("unk_token")));
        int pad = control("[PAD]");
        check(unknown != pad && unknown != cls && unknown != sep);
        settings = declared(root, pad);
        int template = 0;
        if (root.get("post_processor") != null) {
            var post = object(root.get("post_processor"));
            if ("TemplateProcessing".equals(post.get("type"))) {
                keys(post, "type", "single", "pair", "special_tokens");
                check(List.of(Map.of("SpecialToken", Map.of("id", "[CLS]", "type_id", 0)),
                        Map.of("Sequence", Map.of("id", "A", "type_id", 0)),
                        Map.of("SpecialToken", Map.of("id", "[SEP]", "type_id", 0))).equals(post.get("single")));
                check(post.get("pair") == null || List.of(Map.of("SpecialToken", Map.of("id", "[CLS]", "type_id", 0)),
                        Map.of("Sequence", Map.of("id", "A", "type_id", 0)),
                        Map.of("SpecialToken", Map.of("id", "[SEP]", "type_id", 0)),
                        Map.of("Sequence", Map.of("id", "B", "type_id", 1)),
                        Map.of("SpecialToken", Map.of("id", "[SEP]", "type_id", 1))).equals(post.get("pair")),
                        "post_processor.pair", "expected the BERT pair template");
                check(Map.of("[CLS]", Map.of("id", "[CLS]", "ids", List.of(cls), "tokens", List.of("[CLS]")),
                        "[SEP]", Map.of("id", "[SEP]", "ids", List.of(sep), "tokens", List.of("[SEP]")))
                        .equals(post.get("special_tokens")));
                template = post.get("pair") == null ? 1 : 2;
            } else {
                check(Map.of("type", "BertProcessing", "cls", List.of("[CLS]", cls), "sep", List.of("[SEP]", sep))
                        .equals(post));
                template = 2;
            }
        }
        for (int i = 0; i < tokens.length; i++) {
            if (types[i] != 1) continue;
            String token = tokens[i];
            check(!token.isEmpty() && !token.contains("▁") && !token.equals("##"));
            tokens[i] = token.startsWith("##") ? token.substring(2) : "▁" + token;
        }
        return new TokenizerDefinition(tokens, types, null, cls, sep, unknown, pad, true, template);
    }

    /**
     * Validate the declared truncation and padding and render them canonically: keys in lexicographic order, no
     * whitespace, an omitted truncation direction as "Right" and an omitted pad_to_multiple_of as null. An absent
     * and a null section are the same. The result is recorded in the provenance only. It is not part of the
     * definition's identity and is never applied.
     */
    private String declared(Map<String, Object> root, int pad) throws IOException {
        String truncation = "null", padding = "null";
        if (root.get("truncation") != null) {
            var map = section(root.get("truncation"), "truncation", Set.of("max_length", "strategy", "stride"),
                    Set.of("direction"));
            int max = count(map.get("max_length"), "truncation.max_length", 1);
            String strategy = choice(map.get("strategy"), "truncation.strategy", "LongestFirst", "OnlyFirst", "OnlySecond");
            int stride = count(map.get("stride"), "truncation.stride", 0);
            check(stride < max, "truncation.stride", "must be less than truncation.max_length");
            String direction = map.containsKey("direction")
                    ? choice(map.get("direction"), "truncation.direction", "Right", "Left") : "Right";
            truncation = "{\"direction\":\"" + direction + "\",\"max_length\":" + max + ",\"stride\":" + stride
                    + ",\"strategy\":\"" + strategy + "\"}";
        }
        if (root.get("padding") != null) {
            var map = section(root.get("padding"), "padding",
                    Set.of("strategy", "direction", "pad_id", "pad_type_id", "pad_token"), Set.of("pad_to_multiple_of"));
            Object strategy = map.get("strategy");
            String length;
            if ("BatchLongest".equals(strategy)) {
                length = "\"BatchLongest\"";
            } else {
                check(strategy instanceof Map<?, ?> fixed && fixed.size() == 1 && fixed.containsKey("Fixed"),
                        "padding.strategy", "expected \"BatchLongest\" or {\"Fixed\": length}");
                length = "{\"Fixed\":" + count(((Map<?, ?>) strategy).get("Fixed"), "padding.strategy.Fixed", 1) + "}";
            }
            String direction = choice(map.get("direction"), "padding.direction", "Right", "Left");
            Object multiple = map.get("pad_to_multiple_of");
            String multipleText = multiple == null ? "null" : Integer.toString(count(multiple, "padding.pad_to_multiple_of", 1));
            int id = count(map.get("pad_id"), "padding.pad_id", 0);
            int type = count(map.get("pad_type_id"), "padding.pad_type_id", 0);
            Object token = map.get("pad_token");
            check(token instanceof String name && !name.isEmpty(), "padding.pad_token", "expected a token name");
            int named = names.indexOf(token);
            check(named >= 0, "padding.pad_token", "not in the vocabulary");
            check(named == id, "padding.pad_id", "differs from the ID of padding.pad_token");
            check(id == pad, "padding.pad_token", "must name the [PAD] control");
            padding = "{\"direction\":\"" + direction + "\",\"pad_id\":" + id + ",\"pad_to_multiple_of\":" + multipleText
                    + ",\"pad_token\":" + quote((String) token) + ",\"pad_type_id\":" + type + ",\"strategy\":" + length + "}";
        }
        return "{\"padding\":" + padding + ",\"truncation\":" + truncation + "}";
    }

    private static Map<String, Object> section(Object value, String path, Set<String> required, Set<String> optional)
            throws IOException {
        check(value instanceof Map<?, ?>, path, "expected an object or null");
        @SuppressWarnings("unchecked")
        var map = (Map<String, Object>) value;
        for (String key : new java.util.TreeSet<>(map.keySet()))
            check(required.contains(key) || optional.contains(key), TokenizerJson.key(path, key), "unknown key");
        for (String key : required.stream().sorted().toList())
            check(map.containsKey(key), path + "." + key, "missing");
        return map;
    }

    private static int count(Object value, String path, int minimum) throws IOException {
        check(value instanceof Integer number && number >= minimum && number <= SETTING_LIMIT, path,
                "expected an integer from " + minimum + " to " + SETTING_LIMIT);
        return (int) value;
    }

    private static String choice(Object value, String path, String... allowed) throws IOException {
        check(value instanceof String text && List.of(allowed).contains(text), path,
                "expected one of " + String.join(", ", allowed));
        return (String) value;
    }

    private static String quote(String text) {
        var out = new StringBuilder("\"");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else if (c < 0x20) out.append("\\u%04x".formatted((int) c));
            else out.append(c);
        }
        return out.append('"').toString();
    }

    private TokenizerDefinition unigram(Map<String, Object> root, Map<String, Object> model,
                                        Map<String, Object> pre, Map<String, Object> decoder) throws IOException {
        keys(model, "type", "unk_id", "vocab", "byte_fallback");
        var metaspace = Map.of("type", "Metaspace", "replacement", "▁", "prepend_scheme", "always", "split", true);
        check(metaspace.equals(pre) && metaspace.equals(decoder) && off(model, "byte_fallback"));
        check(root.get("post_processor") == null);
        int unknown = id(model.get("unk_id"));
        check(unknown < tokens.length);
        types[unknown] = 2;
        int bos = names.contains("<s>") ? control("<s>") : -1;
        return new TokenizerDefinition(tokens, types, scores, bos, control("</s>"), unknown, -1, true);
    }

    private int control(String name) throws IOException {
        int index = names.indexOf(name);
        check(index >= 0 && types[index] == 3);
        return index;
    }

    private static boolean off(Map<String, Object> map, String key) {
        return Boolean.FALSE.equals(map.getOrDefault(key, false));
    }

    private static void keys(Map<String, Object> map, String... allowed) throws IOException {
        check(Set.of(allowed).containsAll(map.keySet()));
    }

    private static String string(Object value) throws IOException {
        check(value instanceof String && !((String) value).isEmpty());
        return (String) value;
    }

    private static int id(Object value) throws IOException {
        check(value instanceof Integer && (int) value >= 0 && (int) value < 1 << 20);
        return (int) value;
    }

    private static List<?> list(Object value) throws IOException {
        check(value instanceof List<?>);
        return (List<?>) value;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(Object value) throws IOException {
        check(value instanceof Map<?, ?>);
        return (Map<String, Object>) value;
    }
}
