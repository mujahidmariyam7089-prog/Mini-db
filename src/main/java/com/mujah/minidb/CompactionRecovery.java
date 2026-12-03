package com.mujah.minidb;

import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

final class CompactionRecovery {

    private CompactionRecovery() {
    }

    static void writeCommitMarker(String fileName) throws IOException {
        try (FileOutputStream out = new FileOutputStream(
                markerPath(fileName).toFile())) {
            out.write(1);
            out.getFD().sync();
        }
    }

    static void recover(String fileName) throws IOException {
        Path data = Path.of(fileName);
        Path index = Path.of(fileName + ".index");
        Path newData = Path.of(fileName + ".compact");
        Path newIndex = Path.of(fileName + ".index.compact");
        Path marker = markerPath(fileName);

        if (Files.exists(marker)) {
            if (Files.exists(newData)) {
                replace(newData, data);
            }

            if (Files.exists(newIndex)) {
                replace(newIndex, index);
            }

            Files.delete(marker);
        } else {
            Files.deleteIfExists(newData);
            Files.deleteIfExists(newIndex);
        }
    }

    private static Path markerPath(String fileName) {
        return Path.of(fileName + ".compact.commit");
    }

    private static void replace(Path from, Path to) throws IOException {
        try {
            Files.move(from, to,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}