package com.mujah.minidb;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TransactionAtomicityTest {

    @TempDir
    Path tempDir;

    private static String b64(String text) {
        return Base64.getEncoder()
                .encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void commitShouldApplyAllOperations() throws Exception {
        String path = tempDir.resolve("t1.db").toString();

        try (Database db = new Database(path)) {
            db.set("old", "x");

            try (Transaction tx = db.begin()) {
                tx.set("a", "München");
                tx.set("b", "2");
                tx.delete("old");
                tx.commit();
            }

            assertEquals("München", db.get("a"));
            assertEquals("2", db.get("b"));
            assertNull(db.get("old"));
        }
    }

    @Test
    void rollbackShouldApplyNothing() throws Exception {
        String path = tempDir.resolve("t2.db").toString();

        try (Database db = new Database(path)) {
            Transaction tx = db.begin();
            tx.set("a", "1");
            tx.rollback();

            assertNull(db.get("a"));
        }
    }

    @Test
    void completeBatchRecordInWalShouldBeReplayed() throws Exception {
        Path wal = tempDir.resolve("t3.db.wal");
        String path = tempDir.resolve("t3.db").toString();

        try (WalManager manager = new WalManager(wal.toString())) {
            manager.append("BATCH " + b64("SET a=1") + "," + b64("SET b=2"));
        }

        try (Database db = new Database(path)) {
            assertEquals("1", db.get("a"));
            assertEquals("2", db.get("b"));
        }
    }

    @Test
    void tornBatchRecordShouldApplyNothing() throws Exception {
        Path wal = tempDir.resolve("t4.db.wal");
        String path = tempDir.resolve("t4.db").toString();

        Files.write(wal,
                ("123|BATCH " + b64("SET a=1")).getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE);

        try (Database db = new Database(path)) {
            assertNull(db.get("a"));
            assertEquals(0, db.count());
        }
    }

    @Test
    void invalidInputShouldBeRejectedBeforeLogging() throws Exception {
        String path = tempDir.resolve("t5.db").toString();

        try (Database db = new Database(path)) {
            assertThrows(IllegalArgumentException.class,
                    () -> db.set("", "v"));
            assertThrows(IllegalArgumentException.class,
                    () -> db.set("a=b", "v"));
            assertThrows(IllegalArgumentException.class,
                    () -> db.set("k", "line1\nline2"));
            assertThrows(IllegalArgumentException.class,
                    () -> db.set("x".repeat(1001), "v"));

            assertEquals(0, db.count());
        }

        try (Database db = new Database(path)) {
            assertEquals(0, db.count());
        }
    }
}