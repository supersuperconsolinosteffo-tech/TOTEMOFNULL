package io.github.totemofnull.construction;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Discovers and validates schematic files in the plugin schematic directory.
 * Only plain names are accepted, which rules out path traversal, separators and
 * unexpected extensions. The resolved file must remain inside the directory.
 */
public final class SchematicLoader {

    public static final String EXTENSION = ".schem";
    private static final Pattern SAFE_NAME = Pattern.compile("[A-Za-z0-9_\\-]{1,64}");

    private final Path directory;

    public SchematicLoader(Path directory) {
        this.directory = directory.toAbsolutePath().normalize();
    }

    public Path directory() {
        return directory;
    }

    /** Schematic names available in the directory, without extension, sorted. */
    public List<String> list() throws IOException {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(Files::isRegularFile)
                    .map(p -> p.getFileName().toString())
                    .filter(n -> n.endsWith(EXTENSION))
                    .map(n -> n.substring(0, n.length() - EXTENSION.length()))
                    .filter(n -> SAFE_NAME.matcher(n).matches())
                    .sorted()
                    .toList();
        }
    }

    /**
     * Resolves a user-supplied name (with or without the extension) to a file.
     *
     * @throws IllegalArgumentException when the name is unsafe, missing, or exceeds the size limit
     */
    public Path resolve(String rawName, long maxBytes) throws IOException {
        if (rawName == null || rawName.isBlank()) {
            throw new IllegalArgumentException("A schematic name is required.");
        }
        String base = rawName.endsWith(EXTENSION) ? rawName.substring(0, rawName.length() - EXTENSION.length()) : rawName;
        if (!SAFE_NAME.matcher(base).matches()) {
            throw new IllegalArgumentException("Invalid schematic name: only letters, digits, '_' and '-' are allowed.");
        }
        Path file = directory.resolve(base + EXTENSION).normalize();
        if (!file.startsWith(directory)) {
            throw new IllegalArgumentException("Schematic path escapes the schematic directory.");
        }
        if (!Files.isRegularFile(file)) {
            throw new IllegalArgumentException("No schematic named '" + base + "' in " + directory.getFileName() + ".");
        }
        long size = Files.size(file);
        if (size > maxBytes) {
            throw new IllegalArgumentException("Schematic is " + size + " bytes; the limit is " + maxBytes + ".");
        }
        return file;
    }
}
