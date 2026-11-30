package com.mujah.minidb;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WalManagerDurabilityTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldRoundTripNonAsciiText() throws Exception {
        Path path = tempDir.resolve("unicode.wal");

        try (WalManager wal = new WalManager(path.toString())) {
            wal.append("SET city=München");
            wal.append("SET hindi=नमस्ते");
        }

        try (WalManager wal = new WalManager(path.toString())) {
            assertEquals(
                    List.of("SET city=München", "SET hindi=नमस्ते"),
                    wal.readAll());
        }
    }

    @Test
    void shouldIgnoreTornFinalRecord() throws Exception {
        Path path = tempDir.resolve("torn.wal");

        try (WalManager wal = new WalManager(path.toString())) {
            wal.append("SET a=1");
        }

        Files.write(path,
                "12345|SET b=".getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.APPEND);

        try (WalManager wal = new WalManager(path.toString())) {
            assertEquals(List.of("SET a=1"), wal.readAll());
        }
    }

    @Test
    void shouldFailOnCorruptionBeforeTheTail() throws Exception {
        Path path = tempDir.resolve("corrupt.wal");

        try (WalManager wal = new WalManager(path.toString())) {
            wal.append("SET a=1");
            wal.append("SET b=2");
        }

        byte[] bytes = Files.readAllBytes(path);
        bytes[0] = (byte) (bytes[0] == '9' ? '8' : '9');
        Files.write(path, bytes);

        try (WalManager wal = new WalManager(path.toString())) {
            assertThrows(IOException.class, wal::readAll);
        }
    }
}