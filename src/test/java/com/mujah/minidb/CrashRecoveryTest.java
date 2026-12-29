package com.mujah.minidb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.file.Path;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CrashRecoveryTest {

    @TempDir
    Path tempDir;

    private void checkRecovery(SyncPolicy policy) throws Exception {
        String path = tempDir.resolve("crash.db").toString();
        Random random = new Random(42);

        int rounds = 5;
        int totalAcked = 0;
        int[] ackedPerRound = new int[rounds];

        for (int round = 0; round < rounds; round++) {
            String prefix = "r" + round + "-k";
            ackedPerRound[round] = runAndKill(path, prefix, random, policy);
            totalAcked += ackedPerRound[round];

            try (Database db = new Database(path)) {
                for (int r = 0; r <= round; r++) {
                                        for (int i = 0; i < ackedPerRound[r]; i++) {
                        String key = "r" + r + "-k" + i;
                        String actual = db.get(key);

                        if (actual == null) {
                            String data = Files.readString(Path.of(path));
                            boolean inData = data.contains(key + "=value-" + i);

                            try (DiskBPlusTree probe =
                                    new DiskBPlusTree(path + ".index")) {
                                throw new AssertionError("lost " + key
                                        + ": inDataFile=" + inData
                                        + ", inIndexKeys="
                                        + probe.keys().contains(key)
                                        + ", indexGet=" + probe.get(key)
                                        + ", indexKeyCount="
                                        + probe.keys().size());
                            }
                        }

                        assertEquals("value-" + i, actual,
                                "wrong value " + key);
                    }
                }

                long count = db.count();
                assertTrue(count >= totalAcked,
                        "count " + count + " < acked " + totalAcked);
                assertTrue(count <= totalAcked + round + 1,
                        "count " + count + " too high, acked " + totalAcked);
            }
        }
    }

   private int runAndKill(String path, String prefix, Random random, SyncPolicy policy)
            throws Exception {
        String java = System.getProperty("java.home")
                + File.separator + "bin" + File.separator + "java";

        ProcessBuilder builder = new ProcessBuilder(
                java,
                "-cp", System.getProperty("java.class.path"),
                "com.mujah.minidb.CrashWriter",
                path,
                prefix,
                policy.name()
            );
        builder.redirectErrorStream(true);

        Process process = builder.start();
        AtomicInteger acked = new AtomicInteger();

        Thread reader = new Thread(() -> {
            try (BufferedReader in = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = in.readLine()) != null) {
                    if (line.startsWith("ACK ")) {
                        int n = Integer.parseInt(line.substring(4).trim());
                        acked.set(n + 1);
                    }
                }
            } catch (Exception ignored) {
            }
        });
        reader.start();

        long deadline = System.currentTimeMillis() + 15_000;
        while (acked.get() == 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }

        Thread.sleep(random.nextInt(400));

        process.destroyForcibly();
        process.waitFor();
        reader.join(2000);

        assertTrue(acked.get() > 0, "child never acknowledged a write");
        return acked.get();
    }
        @Test
    void recoversAfterKillWithAlways() throws Exception {
        checkRecovery(SyncPolicy.ALWAYS);
    }
        @Test
    void recoversAfterKillWithInterval() throws Exception {
        checkRecovery(SyncPolicy.INTERVAL);
    }

    @Test
    void recoversAfterKillWithNever() throws Exception {
        checkRecovery(SyncPolicy.NEVER);
    }
}