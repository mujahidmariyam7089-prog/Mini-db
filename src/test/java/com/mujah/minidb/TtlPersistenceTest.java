package com.mujah.minidb;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TtlPersistenceTest {

    @TempDir
    Path tempDir;

    @Test
    void ttlShouldSurviveRestart() throws Exception {
        String path = tempDir.resolve("a.db").toString();

        try (Database db = new Database(path)) {
            db.set("session", "abc");
            db.expire("session", 100);
        }

        try (Database db = new Database(path)) {
            Long ttl = db.ttl("session");
            assertNotNull(ttl);
            assertTrue(ttl > 0 && ttl <= 100);
        }
    }

    @Test
    void keyThatExpiredWhileClosedShouldBeGone() throws Exception {
        String path = tempDir.resolve("b.db").toString();

        try (Database db = new Database(path)) {
            db.set("temp", "x");
            db.expire("temp", 1);
        }

        Thread.sleep(1500);

        try (Database db = new Database(path)) {
            assertNull(db.get("temp"));
        }
    }

    @Test
    void deletedKeyShouldNotKeepOldTtl() throws Exception {
        String path = tempDir.resolve("c.db").toString();

        try (Database db = new Database(path)) {
            db.set("k", "v");
            db.expire("k", 100);
            db.delete("k");
        }

        try (Database db = new Database(path)) {
            db.set("k", "new");
            assertNull(db.ttl("k"));
        }
    }
}