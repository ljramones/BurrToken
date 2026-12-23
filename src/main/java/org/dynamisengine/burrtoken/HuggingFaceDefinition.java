package org.dynamisengine.burrtoken;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.dynamisengine.burrtoken.TokenizerJson.check;

/** Import recognized tokenizer pipelines only. Never execute regexes supplied by a file. */
final class HuggingFaceDefinition {
    private static final String LLAMA = "(?i:'s|'t|'re|'ve|'m|'ll|'d)|[^\\r\\n\\p{L}\\p{N}]?\\p{L}+|\\p{N}{1,3}|"
            + " ?[^\\s\\p{L}\\p{N}]+[\\r\\n]*|\\s*[\\r\\n]+|\\s+(?!\\S)|\\s+";
    private final String[] tokens;
    private final int[] types;
    private final float[] scores;
    private final List<String> names;

    static TokenizerDefinition read(Path path, boolean experimental) throws IOException {
        var root = object(TokenizerJson.read(path));
        keys(root, "version", "model", "added_tokens", "normalizer", "pre_tokenizer", "decoder",
                "truncation", "padding", "post_processor", "role_to_token", "piece_normalizer");
        check("1.0".equals(root.get("version")) || "2.0".equals(root.get("version")));
        for (String key : List.of("truncation", "padding", "role_to_token", "piece_normalizer"))
            check(root.get(key) == null);
        var model = object(root.get("model"));
        String type = string(model.get("type"));
        check(type.equals("BPE") || experimental && (type.equals("WordPiece") || type.equals("Unigram")));
        var vocab = new HuggingFaceDefinition(model, list(root.getOrDefault("added_tokens", List.of())));
        var decoder = object(root.get("decoder"));
        if (experimental && type.equals("BPE") && Boolean.TRUE.equals(model.get("byte_fallback")))
            return vocab.gemma(root, model, decoder);
        var pre = object(root.get("pre_tokenizer"));
        if (type.equals("WordPiece")) return vocab.wordPiece(root, model, pre, decoder);
        if (type.equals("Unigram")) {
            check(root.get("normalizer") == null);
            return vocab.unigram(root, model, pre, decoder);
        }
        return vocab.bpe(root, model, pre, decoder, experimental);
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
        if (root.get("post_processor") != null) {
            var post = object(root.get("post_processor"));
            if ("TemplateProcessing".equals(post.get("type"))) {
                keys(post, "type", "single", "pair", "special_tokens");
                check(List.of(Map.of("SpecialToken", Map.of("id", "[CLS]", "type_id", 0)),
                        Map.of("Sequence", Map.of("id", "A", "type_id", 0)),
                        Map.of("SpecialToken", Map.of("id", "[SEP]", "type_id", 0))).equals(post.get("single")));
                check(Map.of("[CLS]", Map.of("id", "[CLS]", "ids", List.of(cls), "tokens", List.of("[CLS]")),
                        "[SEP]", Map.of("id", "[SEP]", "ids", List.of(sep), "tokens", List.of("[SEP]")))
                        .equals(post.get("special_tokens")));
            } else {
                check(Map.of("type", "BertProcessing", "cls", List.of("[CLS]", cls), "sep", List.of("[SEP]", sep))
                        .equals(post));
            }
        }
        for (int i = 0; i < tokens.length; i++) {
            if (types[i] != 1) continue;
            String token = tokens[i];
            check(!token.isEmpty() && !token.contains("▁") && !token.equals("##"));
            tokens[i] = token.startsWith("##") ? token.substring(2) : "▁" + token;
        }
        return new TokenizerDefinition(tokens, types, null, cls, sep, unknown, pad, true);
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
