# MiniDB

MiniDB is a persistent key-value database built from scratch in Java 17. It has a disk-based B+Tree index, an append-only data file, a checksummed write-ahead log, transactions, snapshots, TTL expiry, and a password-protected TCP server with a Redis-style text protocol.

## Features

| Feature | Description |
|---|---|
| Persistent storage | Values are stored in an append-only data file |
| B+Tree index | Keys are indexed on disk using fixed-size pages |
| Buffer pool | Frequently used pages are cached in memory with LRU eviction |
| Write-ahead log | Writes are logged and fsynced before they are applied, then replayed after a crash |
| WAL integrity | Every WAL record carries a CRC32 checksum, and recovery fails loudly on corruption |
| Transactions | Embedded API with commit and rollback, and `MULTI`/`EXEC`/`DISCARD` over the network |
| Atomic counters | Thread-safe `INCR` and `DECR` |
| TTL expiration | Keys expire automatically, and expiry times survive restarts |
| Snapshots | Export and restore the full database state |
| Compaction | Remove obsolete data and reclaim disk space |
| TCP server | Password authentication, bounded thread pool, client limit, and idle timeout |
| Observability | `INFO` and `STATS` report uptime, clients, errors, and per-command counts |
| Logging | SLF4J with Logback |

## Requirements

- Java 17 or newer
- Maven 3.8 or newer

## Getting started

```bash
git clone [https://github.com/YOUR_USERNAME/mini-db.git](https://github.com/YOUR_USERNAME/mini-db.git)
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
            db.expire("session", 60);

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

If `commit()` is never called, the transaction rolls back automatically.

Over the network, `MULTI` starts queueing commands, `EXEC` runs them in order and returns the results separated by `|`, and `DISCARD` drops the queue.

## Snapshots

```java
database.exportTo("backup.snapshot");
database.restoreFrom("backup.snapshot");
```

## Architecture

```text
Client -> MiniDbServer -> Database -> WalManager (checksummed append + fsync)
                                   -> DiskBPlusTree -> PageFile / DiskManager
```

On startup, `Database` replays the WAL. A record with a bad checksum aborts recovery instead of applying corrupt data.

## Project structure

```text
src/main/java/com/mujah/minidb/
├── Main.java
├── MiniDbServer.java
├── MiniDbClient.java
├── Database.java
├── Transaction.java
├── WalManager.java
├── DiskManager.java
├── DiskBPlusTree.java
├── BPlusTree.java
├── BPlusTreeNode.java
├── Page.java
├── PageFile.java
├── CommandParser.java
└── config/ServerConfig.java
```

## Testing

```bash
mvn clean test
```

The tests cover WAL recovery and corruption detection, transactions, and compaction. End-to-end tests run a real server over sockets and check authentication, `INFO`, `SHUTDOWN`, and the client limit.

## Roadmap

- Range scans and cursor-based iteration
- WAL segment rotation and checkpoints
- Configurable fsync policy
- Replication
- TLS support

## License

MIT