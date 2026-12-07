package com.mujah.minidb;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class EscapingTest {

    @TempDir
    Path tempDir;

    @Test
    void specialCharactersSurviveRestartAndCompaction() throws Exception {
        String path = tempDir.resolve("esc.db").toString();

        try (Database db = new Database(path)) {
            db.set("key=with=equals", "line1\nline2\r\nend");
            db.compact();
        }

        try (Database db = new Database(path)) {
            assertEquals("line1\nline2\r\nend",
                    db.get("key=with=equals"));
        }
    }

    @Test
    void deleteAndExpireHandleSpecialKeys() throws Exception {
        String path = tempDir.resolve("esc2.db").toString();

        try (Database db = new Database(path)) {
            db.set("a=b\nc", "v");
            db.expire("a=b\nc", 100);
            db.set("x=y", "v2");
            db.delete("x=y");
        }

        try (Database db = new Database(path)) {
            assertEquals("v", db.get("a=b\nc"));
            assertNull(db.get("x=y"));
        }
    }
}