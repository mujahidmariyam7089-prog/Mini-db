package com.mujah.minidb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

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
}