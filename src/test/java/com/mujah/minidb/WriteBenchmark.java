package com.mujah.minidb;

import java.nio.file.Path;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WriteBenchmark {

    @TempDir
    Path tempDir;

    @Test
    void measure() throws Exception {
        for (SyncPolicy policy : SyncPolicy.values()) {
            run(policy);
        }
    }

    private void run(SyncPolicy policy) throws Exception {
        int n = 500;
        long[] writeNanos = new long[n];
        long[] readNanos = new long[n];

        try (Database db = new Database(
                tempDir.resolve("bench-" + policy + ".db").toString(),
                policy)) {

            long start = System.nanoTime();
            for (int i = 0; i < n; i++) {
                long t = System.nanoTime();
                db.set("key" + i, "value" + i);
                writeNanos[i] = System.nanoTime() - t;
            }
            long writeTotal = System.nanoTime() - start;

            start = System.nanoTime();
            for (int i = 0; i < n; i++) {
                long t = System.nanoTime();
                db.get("key" + i);
                readNanos[i] = System.nanoTime() - t;
            }
            long readTotal = System.nanoTime() - start;

            report(policy + " WRITE", n, writeTotal, writeNanos);
            report(policy + " READ", n, readTotal, readNanos);
        }
    }

    private void report(String name, int n, long total, long[] samples) {
        Arrays.sort(samples);
        double seconds = total / 1_000_000_000.0;
        System.out.printf(
                "BENCH %s: %d ops in %.2f s = %.0f ops/s, p50=%.3f ms, p99=%.3f ms%n",
                name, n, seconds, n / seconds,
                samples[n / 2] / 1e6,
                samples[(int) (n * 0.99)] / 1e6);
    }
}