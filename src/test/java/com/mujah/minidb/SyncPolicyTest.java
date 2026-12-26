package com.mujah.minidb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SyncPolicyTest {

    @TempDir
    Path tempDir;

    @Test
    void neverPolicyKeepsDataAfterCleanClose() throws Exception {
        String path = tempDir.resolve("never.db").toString();

        try (Database db = new Database(path, SyncPolicy.NEVER)) {
            db.set("a", "1");
            db.set("b", "2");
            db.delete("a");
        }

        try (Database db = new Database(path)) {
            assertNull(db.get("a"));
            assertEquals("2", db.get("b"));
        }
    }
        @Test
    void intervalPolicyKeepsDataAfterCleanClose() throws Exception {
        String path = tempDir.resolve("interval.db").toString();

        try (Database db = new Database(path, SyncPolicy.INTERVAL, 20)) {
            db.set("a", "1");
            db.set("b", "2");
            Thread.sleep(60);
            db.delete("a");
        }

        try (Database db = new Database(path)) {
            assertNull(db.get("a"));
            assertEquals("2", db.get("b"));
        }
    }

    @Test
    void intervalRejectsNonPositiveInterval() {
        String path = tempDir.resolve("bad.db").toString();

        assertThrows(IllegalArgumentException.class,
                () -> new Database(path, SyncPolicy.INTERVAL, 0));
    }
}