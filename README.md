# MiniDB

MiniDB is a persistent key-value database built from scratch in Java 25. It has a disk-based B+Tree index with checksummed pages, an append-only data file, a checksummed write-ahead log, atomic transactions, snapshots, TTL expiry, crash-safe compaction, and a password-protected TCP server with a Redis-style text protocol.

## Features

| Feature | Description |
|---|---|
| Persistent storage | Values are stored in an append-only data file with delete tombstones |
| B+Tree index | Keys are indexed on disk using fixed-size pages |
| Page checksums | Every index page carries a CRC32, so corruption is detected on read |
| Index rebuild | A corrupt index is deleted and rebuilt from the data file on startup |
| Buffer pool | Frequently used pages are cached in memory with LRU eviction |
| Write-ahead log | Writes are logged and fsynced before they are applied, then replayed after a crash |
| WAL integrity | Every WAL record carries a CRC32 checksum. A torn final record is ignored, and corruption earlier in the log aborts recovery |
| Transactions | Commit writes one atomic batch WAL record. Embedded API with commit and rollback, and `MULTI`/`EXEC`/`DISCARD` over the network |
| Atomic counters | Thread-safe `INCR` and `DECR` |
| TTL expiration | Keys expire automatically, and expiry times survive restarts |
| Snapshots | Export and restore the full database state |
| Compaction | Reclaims disk space using temp files and a commit marker, so a crash mid-compaction is recoverable |
| UTF-8 and escaping | Non-ASCII text is stored correctly. Keys and values may contain `=`, newlines and backslashes |
| TCP server | Password authentication, bounded thread pool, client limit, and idle timeout |
| Observability | `INFO` and `STATS` report uptime, clients, errors, and per-command counts |
| Logging | SLF4J with Logback |


## Requirements

- Java 25 or newer
- Maven 3.8 or newer

## Getting started

```bash
git clone https://github.com/mujahidmariyam7089-prog/Mini-db.git
cd mini-db
mvn clean test
```

## Running the server

The server reads its configuration from environment variables.

| Variable | Default | Description |
|---|---|---|
| `MINIDB_PASSWORD` | none (required) | Password clients send with `AUTH` |
| `MINIDB_PORT` | `6379` | TCP port |
| `MINIDB_DATA` | `data.db` | Data file path |

```bash
export MINIDB_PASSWORD=your-password
mvn clean package
java -cp target/classes com.mujah.minidb.Main server
```

In a second terminal:

```bash
export MINIDB_PASSWORD=your-password
java -cp target/classes com.mujah.minidb.Main client
```

## Commands

| Command | Description |
|---|---|
| `AUTH password` | Authenticate the connection |
| `SET key value` | Store a value |
| `GET key` | Read a value (`NULL` if missing) |
| `DELETE key` | Remove a key |
| `EXISTS key` | `TRUE` or `FALSE` |
| `COUNT` | Number of keys |
| `INCR key` / `DECR key` | Atomic integer increment or decrement |
| `APPEND key value` | Append to an existing value |
| `GETDEL key` | Read and delete in one step |
| `TYPE key` | `string` or `none` |
| `KEYS pattern` | List matching keys |
| `EXPIRE key seconds` | Set a time to live |
| `TTL key` | Remaining seconds to live |
| `FLUSHALL` | Delete every key |
| `MULTI` / `EXEC` / `DISCARD` | Queue commands and run them together |
| `INFO` | Uptime, clients, errors, per-command counts |
| `STATS` | Clients, commands processed, key count |
| `PING` | Replies `PONG` |
| `SCAN start end` | List keys in a range |
| `SHUTDOWN` | Stop the server (requires AUTH) |

## Embedded usage

```java
import com.mujah.minidb.Database;

public class Demo {
    public static void main(String[] args) throws Exception {
        try (Database db = new Database("mydb")) {
            db.set("name", "Mujah");
            db.set("city", "Mumbai");

            System.out.println(db.get("name"));

            db.increment("visits");
            db.expire("name", 60);

            System.out.println(db.stats());
        }
    }
}
```


## Transactions

```java
try (Database db = new Database("mydb")) {
    try (Transaction tx = db.begin()) {
        tx.set("name", "Mujah");
        tx.set("city", "Mumbai");
        tx.commit();
    }
}
```

If `commit()` is never called, the transaction rolls back automatically. A commit is written to the WAL as a single batch record, so after a crash either every operation in the transaction is applied or none are.

Over the network, `MULTI` starts queueing commands, `EXEC` runs them in order and returns the results separated by `|`, and `DISCARD` drops the queue.

## Snapshots

```java
database.exportTo("backup.snapshot");
database.restoreFrom("backup.snapshot");
```

## Architecture

```text
Client -> MiniDbServer -> Database -> WalManager (checksummed append + fsync)
                                   -> DiskBPlusTree -> PageFile (checksummed pages)
                                   -> DiskManager (append-only data file)
                                   -> TtlStore (expiry sidecar)
```

Every write follows the same path: append to the WAL, apply to the data file and index, fsync both, then clear the WAL. On startup, `Database` validates the index and rebuilds it from the data file if any page fails its checksum. It then replays the WAL.

## Durability model

- A torn final WAL record is treated as an unfinished write and ignored.
- A bad checksum earlier in the WAL aborts recovery instead of applying corrupt data.
- Compaction writes new files first, then commits with a marker. `CompactionRecovery` finishes or discards an interrupted compaction on the next start.
- Each write does multiple fsyncs. This favors correctness over throughput.

## Known limitations

- Throughput is low because of the per-write fsync policy.
- The B+Tree uses a small fan-out (`MAX_KEYS = 3`), and freed pages are not reused.
- An index split writes several pages. A crash mid-split is caught by page checksums, and the index is rebuilt, but the rebuild scans the whole data file.
- Single node only. There is no replication.

## Project structure

```text
src/main/java/com/mujah/minidb/
├── Main.java
├── MiniDbServer.java
├── MiniDbClient.java
├── CommandParser.java
├── Database.java
├── Transaction.java
├── WalManager.java
├── DiskManager.java
├── DiskBPlusTree.java
├── Page.java
├──Codec.java
├──BPlusTree.java
├──BPlusTreeNode.java
├── PageFile.java
├── TtlStore.java
├── CompactionRecovery.java
├── config/
│   └── ServerConfig.java
src/test/java/com/mujah/minidb/
└── ... one test class per component
```

## Testing

```bash
mvn clean test
```

The suite has 63 tests. It covers WAL recovery, torn-tail handling and corruption detection, transaction atomicity, compaction and its crash recovery, TTL persistence, UTF-8 and escaping, index corruption and rebuild, and concurrent readers and writers. End-to-end tests run a real server over sockets and check authentication, `INFO`, `SHUTDOWN`, and the client limit.

## Roadmap

- Cursor-based iteration for large scans
- WAL segment rotation and checkpoints
- Configurable fsync policy
- Larger B+Tree pages and freed-page reuse
- Replication
- TLS support

## Durability and sync policies

MiniDB accepts a `SyncPolicy` when opening a database. The default is
`ALWAYS`.

| Policy | Survives process kill | Survives power loss | Write throughput (500 ops) |
|---|---|---|---|
| `ALWAYS` | Yes | Yes | ~250–310 writes/s |
| `INTERVAL` | Yes | Loses up to one interval (100 ms by default) | ~1,900 writes/s |
| `NEVER` | Yes | Loses everything since the OS last flushed | ~2,900–5,400 writes/s |

`ALWAYS` fsyncs the WAL, data file and index on every write. That is the
safest choice and the default.

`INTERVAL` skips the per-write fsync and runs a background sync every
`syncIntervalMs` (100 ms by default), plus a final sync on close. Writes
still reach the OS immediately, so a killed process loses nothing.

`NEVER` relies on the operating system to flush data eventually. It is
fastest and appropriate for caches and tests, not for data you cannot
rebuild.

Benchmarks are single runs of 500 operations with no warm-up. Compare
policies within one run, not across runs.

