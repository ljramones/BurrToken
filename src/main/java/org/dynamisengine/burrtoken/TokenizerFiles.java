package org.dynamisengine.burrtoken;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

final class TokenizerFiles {
    private TokenizerFiles() {}

    static Tokenizer load(Path path, boolean experimental, String pin) throws IOException {
        Path file = Files.isDirectory(path) ? discover(path) : path;
        if (!Files.isRegularFile(file)) throw new IOException("Expected a local tokenizer file");
        boolean gguf;
        try (var in = Files.newInputStream(file)) {
            gguf = Arrays.equals(in.readNBytes(4), new byte[]{'G', 'G', 'U', 'F'});
        }
        if (gguf) {
            if (experimental) return pin == null ? GgufTokenizer.loadExperimental(file)
                    : GgufTokenizer.loadExperimental(file, pin);
            return pin == null ? GgufTokenizer.load(file) : GgufTokenizer.load(file, pin);
        }
        var definition = HuggingFaceDefinition.read(file, experimental);
        return pin == null ? Tokenizer.prepare(definition) : Tokenizer.prepare(definition, pin);
    }

    private static Path discover(Path dir) throws IOException {
        Path selected = null;
        try (var entries = Files.newDirectoryStream(dir)) {
            for (Path entry : entries) {
                String name = entry.getFileName().toString();
                if (!name.equals("tokenizer.json") && !name.toLowerCase(Locale.ROOT).endsWith(".gguf")) continue;
                if (!Files.isRegularFile(entry)) continue;
                if (selected != null) throw new IOException("Multiple tokenizer candidates. Supply a file path");
                selected = entry;
            }
        }
        if (selected == null) throw new IOException("No tokenizer.json or GGUF file in directory");
        return selected;
    }
}
