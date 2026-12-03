package com.mujah.minidb;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompactionTest {

    @TempDir
    Path tempDir;

    @Test
    void compactionShouldShrinkFileAndKeepLatestValues() throws Exception {
        Path dataPath = tempDir.resolve("c1.db");
        String path = dataPath.toString();

        try (Database db = new Database(path)) {
            for (int i = 0; i < 50; i++) {
                db.set("k", "value" + i);
            }

            long before = Files.size(dataPath);
            db.compact();
            long after = Files.size(dataPath);

            assertTrue(after < before);
            assertEquals("value49", db.get("k"));
        }

        try (Database db = new Database(path)) {
            assertEquals("value49", db.get("k"));
        }
    }

    @Test
    void compactionShouldNotResurrectDeletedKeys() throws Exception {
        String path = tempDir.resolve("c2.db").toString();

        try (Database db = new Database(path)) {
            db.set("a", "1");
            db.set("b", "2");
            db.delete("a");
            db.compact();

            assertNull(db.get("a"));
            assertEquals("2", db.get("b"));
            assertEquals(1, db.count());
        }
    }

    @Test
    void recoveryShouldFinishCommittedCompaction() throws Exception {
        Path data = tempDir.resolve("c3.db");
        Path newData = tempDir.resolve("c3.db.compact");
        Path marker = tempDir.resolve("c3.db.compact.commit");

        Files.writeString(data, "old");
        Files.writeString(newData, "new");
        Files.writeString(marker, "1");

        CompactionRecovery.recover(data.toString());

        assertEquals("new", Files.readString(data));
        assertFalse(Files.exists(newData));
        assertFalse(Files.exists(marker));
    }

    @Test
    void recoveryShouldDiscardUncommittedCompaction() throws Exception {
        Path data = tempDir.resolve("c4.db");
        Path newData = tempDir.resolve("c4.db.compact");
        Path newIndex = tempDir.resolve("c4.db.index.compact");

        Files.writeString(data, "old");
        Files.writeString(newData, "partial");
        Files.writeString(newIndex, "partial");

        CompactionRecovery.recover(data.toString());

        assertEquals("old", Files.readString(data));
        assertFalse(Files.exists(newData));
        assertFalse(Files.exists(newIndex));
    }
}