package com.mujah.minidb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DiskManagerTornTailTest {

    @TempDir
    Path tempDir;

    @Test
    void trimsTornTailOnOpen() throws IOException {
        Path file = tempDir.resolve("torn.log");
        Files.writeString(file, "alpha=1\nbeta=2\ngamma-par");

        DiskManager disk = new DiskManager(file.toString());

        try {
            disk.appendLine("delta=4");
            assertEquals(List.of("alpha=1", "beta=2", "delta=4"), disk.readAllLines());
        } finally {
            disk.close();
        }
    }

    @Test
    void leavesCleanFileUntouched() throws IOException {
        Path file = tempDir.resolve("clean.log");
        Files.writeString(file, "alpha=1\nbeta=2\n");

        DiskManager disk = new DiskManager(file.toString());

        try {
            disk.appendLine("gamma=3");
            assertEquals(List.of("alpha=1", "beta=2", "gamma=3"), disk.readAllLines());
        } finally {
            disk.close();
        }
    }

    @Test
    void clearsFileThatIsOnlyATornLine() throws IOException {
        Path file = tempDir.resolve("all-torn.log");
        Files.writeString(file, "alpha=1");

        DiskManager disk = new DiskManager(file.toString());

        try {
            assertTrue(disk.readAllLines().isEmpty());
            disk.appendLine("beta=2");
            assertEquals(List.of("beta=2"), disk.readAllLines());
        } finally {
            disk.close();
        }
    }
}