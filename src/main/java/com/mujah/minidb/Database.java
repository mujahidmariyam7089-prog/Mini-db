package com.mujah.minidb;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

public class Database implements AutoCloseable {

    private static final System.Logger LOGGER = System.getLogger(Database.class.getName());

    private final String fileName;
    private final DiskManager diskManager;
    private final DiskBPlusTree index;
    private final WalManager wal;
    private final TtlStore ttlStore;
    private final ReentrantLock lock = new ReentrantLock();
    private final Map<String, Long> expiryTimes = new HashMap<>();
    private final ScheduledExecutorService expiryScheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "mini-db-expiry");
        thread.setDaemon(true);
        return thread;
    });

    private static final int WAL_COMPACTION_THRESHOLD = 100;
    private int operationsSinceCompaction = 0;

    public Database(String fileName) throws IOException {
        this.fileName = fileName;
        this.diskManager = new DiskManager(fileName);
        this.index = new DiskBPlusTree(fileName + ".index");
        this.wal = new WalManager(fileName + ".wal");
        this.ttlStore = new TtlStore(fileName + ".ttl");

        expiryTimes.putAll(ttlStore.load());
        recoverFromWal();
        startExpirySweeper();
    }

    private void recoverFromWal() throws IOException {
        List<String> records;

        try {
            records = wal.readAll();
        } catch (IOException e) {
            throw new IOException(
                    "WAL recovery failed: " + e.getMessage(), e);
        }
        for (String record : records) {
            if (record.startsWith("SET ")) {
                String body = record.substring(4);
                int equalsPosition = body.indexOf('=');

                if (equalsPosition > 0) {
                    String key = body.substring(0, equalsPosition);
                    String value = body.substring(equalsPosition + 1);
                    applySet(key, value);
                }
            } else if (record.startsWith("DEL ")) {
                applyDelete(record.substring(4));
            } else if (record.startsWith("EXPIRE ")) {
                String body = record.substring(7);
                int equalsPosition = body.indexOf('=');

                if (equalsPosition > 0) {
                    String key = body.substring(0, equalsPosition);
                    long expiresAt = Long.parseLong(
                            body.substring(equalsPosition + 1));

                    if (System.currentTimeMillis() < expiresAt) {
                        expiryTimes.put(key, expiresAt);
                    }
                }
            }
        }
        syncStorage();
        persistTtls();
        wal.clear();
    }

    private void syncStorage() throws IOException {
        diskManager.sync();
        index.sync();
    }

    private void applySet(String key, String value) throws IOException {
        long newOffset = diskManager.appendLine(key + "=" + value);
        index.put(key, newOffset);
    }

    private void applyDelete(String key) throws IOException {
        index.remove(key);

        if (expiryTimes.remove(key) != null) {
            index.sync();
            persistTtls();
        }
    }

    private void persistTtls() throws IOException {
        ttlStore.save(expiryTimes);
    }

    public void set(String key, String value) throws IOException {
        lock.lock();

        try {
            wal.append("SET " + key + "=" + value);
            applySet(key, value);
            syncStorage();
            wal.clear();
            maybeCompactWal();
        } finally {
            lock.unlock();
        }
    }

    public String get(String key) throws IOException {
        lock.lock();

        try {
            Long expiry = expiryTimes.get(key);

            if (expiry != null && System.currentTimeMillis() >= expiry) {
                delete(key);
                return null;
            }

            Long offset = index.get(key);

            if (offset == null) {
                return null;
            }

            String line = diskManager.readLineAt(offset);

            if (line == null) {
                return null;
            }

            int equalsPosition = line.indexOf('=');

            if (equalsPosition == -1) {
                return null;
            }

            String storedKey = line.substring(0, equalsPosition);

            if (!storedKey.equals(key)) {
                return null;
            }

            return line.substring(equalsPosition + 1);
        } finally {
            lock.unlock();
        }
    }

    public boolean exists(String key) throws IOException {
        lock.lock();

        try {
            return index.get(key) != null;
        } finally {
            lock.unlock();
        }
    }

    public long increment(String key) throws IOException {
        lock.lock();

        try {
            String currentValue = get(key);
            long number = currentValue == null
                    ? 0
                    : Long.parseLong(currentValue);

            number++;
            set(key, String.valueOf(number));

            return number;
        } finally {
            lock.unlock();
        }
    }

    public long decrement(String key) throws IOException {
        lock.lock();

        try {
            String currentValue = get(key);
            long number = currentValue == null
                    ? 0
                    : Long.parseLong(currentValue);

            number--;
            set(key, String.valueOf(number));

            return number;
        } finally {
            lock.unlock();
        }
    }

    public int count() throws IOException {
        lock.lock();

        try {
            return index.keys().size();
        } finally {
            lock.unlock();
        }
    }

    public List<String> keys(String pattern) throws IOException {
        lock.lock();

        try {
            List<String> result = new ArrayList<>();

            for (String key : index.keys()) {
                if (matches(key, pattern)) {
                    result.add(key);
                }
            }

            return result;
        } finally {
            lock.unlock();
        }
    }

    private boolean matches(String key, String pattern) {
        if (pattern.equals("*")) {
            return true;
        }

        if (pattern.indexOf('*') == -1) {
            return key.equals(pattern);
        }

        String[] parts = pattern.split("\\*", -1);

        if (parts.length == 2) {
            String prefix = parts[0];
            String suffix = parts[1];

            if (prefix.isEmpty() && suffix.isEmpty()) {
                return true;
            }

            if (!prefix.isEmpty() && !key.startsWith(prefix)) {
                return false;
            }

            if (!suffix.isEmpty() && !key.endsWith(suffix)) {
                return false;
            }

            if (!prefix.isEmpty() && !suffix.isEmpty()
                    && key.length() < prefix.length() + suffix.length()) {
                return false;
            }

            return true;
        }

        return key.equals(pattern);
    }

    public void delete(String key) throws IOException {
        lock.lock();

        try {
            wal.append("DEL " + key);
            applyDelete(key);
            syncStorage();
            wal.clear();
            maybeCompactWal();
        } finally {
            lock.unlock();
        }
    }

    public List<String> listAll() throws IOException {
        lock.lock();

        try {
            List<String> result = new ArrayList<>();

            for (String key : index.keys()) {
                String value = get(key);

                if (value != null) {
                    result.add(key + " = " + value);
                }
            }

            return result;
        } finally {
            lock.unlock();
        }
    }

    public void compact() throws IOException {
        lock.lock();

        try {
            List<String> keys = index.keys();
            List<String> lines = new ArrayList<>();

            for (String key : keys) {
                String value = get(key);

                if (value != null) {
                    lines.add(key + "=" + value);
                }
            }

            List<Long> offsets = diskManager.rewriteAll(lines);

            index.clear();

            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                String key = line.substring(0, line.indexOf('='));
                index.put(key, offsets.get(i));
            }
            syncStorage();
        } finally {
            lock.unlock();
        }
    }

    public Transaction begin() {
        return new Transaction(this);
    }

    public void close() throws IOException {
        expiryScheduler.shutdownNow();

        lock.lock();

        try {
            index.close();
            diskManager.close();
            wal.close();
        } finally {
            lock.unlock();
        }
    }

    public String stats() throws IOException {
        lock.lock();

        try {
            long dataSize = diskManager.fileSize();

            java.nio.file.Path indexPath = java.nio.file.Path.of(fileName + ".index");
            long indexSize = java.nio.file.Files.exists(indexPath)
                    ? java.nio.file.Files.size(indexPath)
                    : 0;

            return "keys: " + count()
                    + "\ndata size: " + dataSize + " bytes"
                    + "\nindex size: " + indexSize + " bytes";
        } finally {
            lock.unlock();
        }
    }

    public void exportTo(String snapshotFile) throws IOException {
        lock.lock();

        try (java.io.BufferedWriter writer = java.nio.file.Files.newBufferedWriter(
                java.nio.file.Path.of(snapshotFile))) {

            for (String key : index.keys()) {
                String value = get(key);

                if (value != null) {
                    writer.write(key + "=" + value);
                    writer.newLine();
                }
            }
        } finally {
            lock.unlock();
        }
    }

    public void restoreFrom(String snapshotFile) throws IOException {
        lock.lock();

        try {
            List<String> lines = java.nio.file.Files.readAllLines(
                    java.nio.file.Path.of(snapshotFile));

            for (String line : lines) {
                int equalsPosition = line.indexOf('=');

                if (equalsPosition > 0) {
                    String key = line.substring(0, equalsPosition);
                    String value = line.substring(equalsPosition + 1);
                    set(key, value);
                }
            }
        } finally {
            lock.unlock();
        }
    }

    public void expire(String key, long seconds) throws IOException {
        lock.lock();

        try {
            if (!exists(key)) {
                throw new IllegalArgumentException(
                        "Key does not exist: " + key);
            }

            long expiresAt = System.currentTimeMillis() + seconds * 1000;

            wal.append("EXPIRE " + key + "=" + expiresAt);
            expiryTimes.put(key, expiresAt);
            persistTtls();
            wal.clear();
            maybeCompactWal();
            maybeCompactWal();
        } finally {
            lock.unlock();
        }
    }

    public Long ttl(String key) throws IOException {
        lock.lock();

        try {
            Long expiry = expiryTimes.get(key);

            if (expiry == null) {
                return null;
            }

            long remainingMillis = expiry - System.currentTimeMillis();

            if (remainingMillis <= 0) {
                applyDelete(key);
                return null;
            }

            return remainingMillis / 1000;
        } finally {
            lock.unlock();
        }
    }

    private void startExpirySweeper() {
        expiryScheduler.scheduleAtFixedRate(
                this::removeExpiredKeys,
                1,
                1,
                TimeUnit.SECONDS);
    }

    private void removeExpiredKeys() {
        lock.lock();

        try {
            long now = System.currentTimeMillis();

            for (String key : new ArrayList<>(expiryTimes.keySet())) {
                Long expiry = expiryTimes.get(key);
                if (expiry != null && now >= expiry) {
                    applyDelete(key);
                }
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.log(System.Logger.Level.ERROR,
                    "Expiry sweep failed", e);
        } finally {
            lock.unlock();
        }
    }

    public List<String> scan(String startKey, String endKey) throws IOException {
        lock.lock();

        try {
            List<String> result = new ArrayList<>();

            for (String key : index.keys()) {
                if (key.compareTo(startKey) >= 0
                        && key.compareTo(endKey) <= 0) {
                    result.add(key);
                }
            }

            return result;
        } finally {
            lock.unlock();
        }
    }

    private void maybeCompactWal() throws IOException {
        operationsSinceCompaction++;

        if (operationsSinceCompaction >= WAL_COMPACTION_THRESHOLD) {
            compact();
            operationsSinceCompaction = 0;
        }
    }
}