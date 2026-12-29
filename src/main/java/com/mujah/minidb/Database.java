package com.mujah.minidb;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

public class Database implements AutoCloseable {

    private static final System.Logger LOGGER = System.getLogger(Database.class.getName());

    private static final int MAX_KEY_BYTES = 1000;
    private static final int MIN_STALE_BEFORE_COMPACTION = 100;
    private static final long DEFAULT_SYNC_INTERVAL_MS = 100;
    private final long syncIntervalMs;
    private ScheduledExecutorService syncScheduler;
    private final String fileName;
    private DiskManager diskManager;
    private DiskBPlusTree index;
    private final WalManager wal;
    private final TtlStore ttlStore;
    private final ReentrantLock lock = new ReentrantLock();
    private final Map<String, Long> expiryTimes = new HashMap<>();
    private final SyncPolicy syncPolicy;
    private final ScheduledExecutorService expiryScheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {

        Thread thread = new Thread(runnable, "mini-db-expiry");
        thread.setDaemon(true);
        return thread;
    });

    private int staleLines = 0;
    private int liveCount = 0;

    public Database(String fileName) throws IOException {
        this(fileName, SyncPolicy.ALWAYS);
    }

    public Database(String fileName, SyncPolicy syncPolicy)
            throws IOException {
        this(fileName, syncPolicy, DEFAULT_SYNC_INTERVAL_MS);
    }

    public Database(String fileName, SyncPolicy syncPolicy,
            long syncIntervalMs) throws IOException {
        if (syncIntervalMs <= 0) {
            throw new IllegalArgumentException(
                    "Sync interval must be positive");
        }

        this.syncPolicy = syncPolicy;
        this.syncIntervalMs = syncIntervalMs;
        this.fileName = fileName;

        CompactionRecovery.recover(fileName);

        DiskManager dm = null;
        DiskBPlusTree idx = null;
        WalManager walManager = null;
        try {
            dm = new DiskManager(fileName);
            this.diskManager = dm;

            try {
                idx = new DiskBPlusTree(fileName + ".index");
                idx.keys();
            } catch (IOException e) {
                closeQuietly(idx);
                idx = null;
                Files.deleteIfExists(Path.of(fileName + ".index"));
                idx = new DiskBPlusTree(fileName + ".index");
                this.index = idx;
                rebuildIndexFromDataFile();
            }
            this.index = idx;

            walManager = new WalManager(fileName + ".wal", syncPolicy);
            this.wal = walManager;
            this.ttlStore = new TtlStore(fileName + ".ttl");

            for (Map.Entry<String, Long> entry : ttlStore.load().entrySet()) {
                expiryTimes.put(decodeTtlKey(entry.getKey()), entry.getValue());
            }
            liveCount = index.keys().size();
            recoverFromWal();
            startExpirySweeper();

            if (syncPolicy == SyncPolicy.INTERVAL) {
                syncScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                    Thread thread = new Thread(r, "minidb-sync");
                    thread.setDaemon(true);
                    return thread;
                });
                syncScheduler.scheduleWithFixedDelay(this::backgroundSync,
                        syncIntervalMs, syncIntervalMs,
                        TimeUnit.MILLISECONDS);
            }
        } catch (IOException | RuntimeException e) {
            stopSyncScheduler();
            closeQuietly(walManager);
            closeQuietly(idx);
            closeQuietly(dm);
            expiryScheduler.shutdownNow();
            throw e;
        }
    }

    private static void closeQuietly(AutoCloseable resource) {
        if (resource != null) {
            try {
                resource.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static void closeQuietly(DiskManager manager) {
        if (manager != null) {
            try {
                manager.close();
            } catch (IOException ignored) {
            }
        }
    }

    static void validateKey(String key) {
        if (key == null || key.isEmpty()) {
            throw new IllegalArgumentException("Key must not be empty");
        }

        if (key.getBytes(StandardCharsets.UTF_8).length > MAX_KEY_BYTES) {
            throw new IllegalArgumentException(
                    "Key is longer than " + MAX_KEY_BYTES + " bytes");
        }
    }

    static void validateValue(String value) {
        if (value == null) {
            throw new IllegalArgumentException("Value must not be null");
        }
    }

    private void recoverFromWal() throws IOException {
        List<String> records;

        try {
            records = wal.readAll();
        } catch (IOException e) {
            throw new IOException(
                    "WAL recovery failed: " + e.getMessage(), e);
        }

                if (!records.isEmpty()) {
            rebuildIndexAfterInterruptedWrite();
        }

        for (String record : records) {
            applyWalRecord(record);
        }

        syncStorage();
        persistTtls();
        wal.clear();
    }

    private void applyWalRecord(String record) throws IOException {
        if (record.startsWith("SET ")) {
            String body = record.substring(4);
            int equalsPosition = findUnescapedEquals(body);

            if (equalsPosition > 0) {
                String key = unescape(body.substring(0, equalsPosition));
                String value = unescape(body.substring(equalsPosition + 1));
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
        } else if (record.startsWith("BATCH ")) {
            String body = record.substring(6);

            if (body.isEmpty()) {
                return;
            }

            for (String encoded : body.split(",")) {
                String operation;

                try {
                    operation = new String(
                            Base64.getDecoder().decode(encoded),
                            StandardCharsets.UTF_8);
                } catch (IllegalArgumentException e) {
                    throw new IOException("Corrupted BATCH record", e);
                }

                applyWalRecord(operation);
            }
        }
    }

    private void applySet(String key, String value) throws IOException {
        boolean existed = index.get(key) != null;

        long newOffset = diskManager.appendLine(
                escape(key) + "=" + escape(value));
        index.put(key, newOffset);

        if (existed) {
            staleLines++;
        } else {
            liveCount++;
        }
    }

    private void applyDelete(String key) throws IOException {
        diskManager.appendLine("#DEL " + Base64.getEncoder()
                .encodeToString(key.getBytes(StandardCharsets.UTF_8)));
        index.remove(key);

        if (expiryTimes.remove(key) != null) {
            index.sync();
            persistTtls();
        }
    }

    private void persistTtls() throws IOException {
        Map<String, Long> encoded = new HashMap<>();

        for (Map.Entry<String, Long> entry : expiryTimes.entrySet()) {
            encoded.put(encodeTtlKey(entry.getKey()), entry.getValue());
        }

        ttlStore.save(encoded);
    }

    private void syncStorage() throws IOException {
        diskManager.sync();
        index.sync();
    }

    public void set(String key, String value) throws IOException {
        validateKey(key);
        validateValue(value);

        lock.lock();

        try {
            wal.append("SET " + escape(key) + "=" + escape(value));
            applySet(key, value);
            syncStorageForWrite();
            wal.clear();
            maybeCompactWal();
        } finally {
            lock.unlock();
        }
    }

    void commitBatch(List<String> operations) throws IOException {
        if (operations.isEmpty()) {
            return;
        }

        List<String> encoded = new ArrayList<>();

        for (String operation : operations) {
            encoded.add(Base64.getEncoder().encodeToString(
                    operation.getBytes(StandardCharsets.UTF_8)));
        }

        lock.lock();

        try {
            wal.append("BATCH " + String.join(",", encoded));

            for (String operation : operations) {
                applyWalRecord(operation);
            }

            syncStorageForWrite();
            wal.clear();
            maybeCompactWal();
        } finally {
            lock.unlock();
        }
    }

    public <T> T atomically(Callable<T> action) throws Exception {
        lock.lock();

        try {
            return action.call();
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

            return readStoredValue(key);
        } finally {
            lock.unlock();
        }
    }

    private String readStoredValue(String key) throws IOException {
        Long offset = index.get(key);

        if (offset == null) {
            return null;
        }

        String line = diskManager.readLineAt(offset);

        if (line == null) {
            return null;
        }

        int equalsPosition = findUnescapedEquals(line);

        if (equalsPosition == -1) {
            return null;
        }

        if (!unescape(line.substring(0, equalsPosition)).equals(key)) {
            return null;
        }

        return unescape(line.substring(equalsPosition + 1));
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
            syncStorageForWrite();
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
            List<String> liveKeys = new ArrayList<>();
            List<String> lines = new ArrayList<>();
            long now = System.currentTimeMillis();

            for (String key : index.keys()) {
                Long expiry = expiryTimes.get(key);

                if (expiry != null && now >= expiry) {
                    continue;
                }

                String value = readStoredValue(key);

                if (value != null) {
                    liveKeys.add(key);
                    lines.add(escape(key) + "=" + escape(value));
                }
            }

            Path newData = Path.of(fileName + ".compact");
            Path newIndex = Path.of(fileName + ".index.compact");

            List<Long> offsets = DiskManager.writeFile(newData, lines);
            buildIndexFile(newIndex, liveKeys, offsets);

            CompactionRecovery.writeCommitMarker(fileName);

            diskManager.close();
            index.close();

            try {
                CompactionRecovery.recover(fileName);
            } finally {
                diskManager = new DiskManager(fileName);
                index = new DiskBPlusTree(fileName + ".index");
            }

            staleLines = 0;
            liveCount = liveKeys.size();
        } finally {
            lock.unlock();
        }
    }

    private void buildIndexFile(Path target, List<String> keys,
            List<Long> offsets) throws IOException {
        Files.deleteIfExists(target);

        try (DiskBPlusTree fresh = new DiskBPlusTree(target.toString())) {
            for (int i = 0; i < keys.size(); i++) {
                fresh.put(keys.get(i), offsets.get(i));
            }

            fresh.sync();
        }
    }

    public Transaction begin() {
        return new Transaction(this);
    }

    public void close() throws IOException {
        expiryScheduler.shutdownNow();
        stopSyncScheduler();

        lock.lock();

        try {
            if (syncPolicy == SyncPolicy.INTERVAL) {
                syncStorage();
            }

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

            Path indexPath = Path.of(fileName + ".index");
            long indexSize = Files.exists(indexPath)
                    ? Files.size(indexPath)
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

        try (java.io.BufferedWriter writer = Files.newBufferedWriter(
                Path.of(snapshotFile))) {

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
            List<String> lines = Files.readAllLines(Path.of(snapshotFile));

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
        if (staleLines >= MIN_STALE_BEFORE_COMPACTION
                && staleLines >= liveCount) {
            compact();
        }
    }

    private void rebuildIndexFromDataFile() throws IOException {
        List<String> lines = diskManager.readAllLines();
        List<long[]> offsets = diskManager.lineStartOffsets();
        Map<String, Long> latest = new HashMap<>();

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);

            if (line.startsWith("#DEL ")) {
                String key = new String(
                        Base64.getDecoder().decode(line.substring(5)),
                        StandardCharsets.UTF_8);
                latest.remove(key);
            } else {
                int equalsPosition = findUnescapedEquals(line);

                if (equalsPosition > 0) {
                    latest.put(unescape(line.substring(0, equalsPosition)),
                            offsets.get(i)[0]);
                }
            }
        }

        for (Map.Entry<String, Long> entry : latest.entrySet()) {
            index.put(entry.getKey(), entry.getValue());
        }

        liveCount = latest.size();
        staleLines = lines.size() - latest.size();
    }

    static String escape(String text) {
        StringBuilder result = new StringBuilder();

        for (char c : text.toCharArray()) {
            switch (c) {
                case '\\' -> result.append("\\\\");
                case '=' -> result.append("\\=");
                case '\n' -> result.append("\\n");
                case '\r' -> result.append("\\r");
                default -> result.append(c);
            }
        }

        return result.toString();
    }

    static String unescape(String text) {
        StringBuilder result = new StringBuilder();

        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);

            if (c == '\\' && i + 1 < text.length()) {
                char next = text.charAt(++i);

                switch (next) {
                    case '\\' -> result.append('\\');
                    case '=' -> result.append('=');
                    case 'n' -> result.append('\n');
                    case 'r' -> result.append('\r');
                    default -> result.append(next);
                }
            } else {
                result.append(c);
            }
        }

        return result.toString();
    }

    static int findUnescapedEquals(String line) {
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);

            if (c == '\\') {
                i++;
                continue;
            }

            if (c == '=') {
                return i;
            }
        }

        return -1;
    }

    private static String encodeTtlKey(String key) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(key.getBytes(StandardCharsets.UTF_8));
    }

    private static String decodeTtlKey(String encoded) {
        return new String(Base64.getUrlDecoder().decode(encoded),
                StandardCharsets.UTF_8);
    }

    private void syncStorageForWrite() throws IOException {
        if (syncPolicy == SyncPolicy.ALWAYS) {
            syncStorage();
        }
    }
        private void backgroundSync() {
        lock.lock();

        try {
            syncStorage();
        } catch (IOException | RuntimeException e) {
            LOGGER.log(System.Logger.Level.ERROR,
                    "Background sync failed", e);
        } finally {
            lock.unlock();
        }
    }

    private void stopSyncScheduler() {
        if (syncScheduler == null) {
            return;
        }

        syncScheduler.shutdown();

        try {
            syncScheduler.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
        private void rebuildIndexAfterInterruptedWrite() throws IOException {
        index.close();
        Files.deleteIfExists(Path.of(fileName + ".index"));
        index = new DiskBPlusTree(fileName + ".index");
        rebuildIndexFromDataFile();
    }
}