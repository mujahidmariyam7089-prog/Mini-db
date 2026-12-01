package com.mujah.minidb;

import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;

class TtlStore {

    private final Path path;
    private final Path tempPath;

    TtlStore(String fileName) {
        this.path = Path.of(fileName);
        this.tempPath = Path.of(fileName + ".tmp");
    }

    Map<String, Long> load() throws IOException {
        Map<String, Long> result = new HashMap<>();

        if (!Files.exists(path)) {
            return result;
        }

        for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
            if (line.isBlank()) {
                continue;
            }

            int separator = line.indexOf('|');

            if (separator <= 0) {
                throw new IOException("Corrupted TTL file: bad line");
            }

            try {
                long expiresAt = Long.parseLong(line.substring(0, separator));
                result.put(line.substring(separator + 1), expiresAt);
            } catch (NumberFormatException e) {
                throw new IOException("Corrupted TTL file: bad timestamp", e);
            }
        }

        return result;
    }

    void save(Map<String, Long> ttls) throws IOException {
        StringBuilder text = new StringBuilder();

        for (Map.Entry<String, Long> entry : ttls.entrySet()) {
            text.append(entry.getValue())
                    .append('|')
                    .append(entry.getKey())
                    .append('\n');
        }

        byte[] bytes = text.toString().getBytes(StandardCharsets.UTF_8);

        try (FileOutputStream out = new FileOutputStream(tempPath.toFile())) {
            out.write(bytes);
            out.getFD().sync();
        }

        try {
            Files.move(tempPath, path,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tempPath, path, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}