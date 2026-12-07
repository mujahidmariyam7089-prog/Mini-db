package com.mujah.minidb;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class IndexRecoveryTest {

    @TempDir
    Path tempDir;

    @Test
    void corruptIndexPageShouldTriggerRebuild() throws Exception {
        String path = tempDir.resolve("r1.db").toString();

        try (Database db = new Database(path)) {
            db.set("a", "1");
            db.set("b", "München");
            db.set("gone", "x");
            db.delete("gone");
        }

        Path index = tempDir.resolve("r1.db.index");
        byte[] bytes = Files.readAllBytes(index);
        bytes[4095] = (byte) (bytes[4095] ^ 0xFF);
        Files.write(index, bytes, StandardOpenOption.TRUNCATE_EXISTING);

        try (Database db = new Database(path)) {
            assertEquals("1", db.get("a"));
            assertEquals("München", db.get("b"));
            assertNull(db.get("gone"));
            assertEquals(2, db.count());
        }
    }
}