package com.mujah.minidb;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class Utf8StorageTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldStoreAndReadNonAsciiValuesAfterRestart() throws Exception {
        String path = tempDir.resolve("utf8.db").toString();

        try (Database db = new Database(path)) {
            db.set("city", "München");
            db.set("hindi", "नमस्ते");
            db.set("ключ", "значение");
        }

        try (Database db = new Database(path)) {
            assertEquals("München", db.get("city"));
            assertEquals("नमस्ते", db.get("hindi"));
            assertEquals("значение", db.get("ключ"));
        }
    }

    @Test
    void shouldKeepNonAsciiValuesThroughCompaction() throws Exception {
        String path = tempDir.resolve("compact.db").toString();

        try (Database db = new Database(path)) {
            db.set("city", "München");

            for (int i = 0; i < 150; i++) {
                db.set("filler" + i, "x" + i);
            }
            db.compact();
            assertEquals("München", db.get("city"));
        }

        try (Database db = new Database(path)) {
            assertEquals("München", db.get("city"));
        }
    }
}