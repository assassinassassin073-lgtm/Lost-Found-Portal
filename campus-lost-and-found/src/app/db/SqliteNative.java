package app.db;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lightweight, thread-safe Java 25 FFM wrapper around Windows' built-in winsqlite3.dll.
 * Provides parameterized queries, transactions, and clean resource management with zero external JARs.
 */
public final class SqliteNative implements AutoCloseable {
    private static final int SQLITE_OK = 0;
    private static final int SQLITE_INTEGER = 1;
    private static final int SQLITE_FLOAT = 2;
    private static final int SQLITE_NULL = 5;
    private static final int SQLITE_ROW = 100;
    private static final int SQLITE_DONE = 101;
    private static final MemorySegment SQLITE_TRANSIENT = MemorySegment.ofAddress(-1L);

    private static final Linker LINKER = Linker.nativeLinker();
    private static final SymbolLookup LIB = SymbolLookup.libraryLookup("C:\\Windows\\System32\\winsqlite3.dll", Arena.global());

    private static final MethodHandle MH_OPEN = downcall("sqlite3_open",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
    private static final MethodHandle MH_CLOSE = downcall("sqlite3_close",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
    private static final MethodHandle MH_EXEC = downcall("sqlite3_exec",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
    private static final MethodHandle MH_PREPARE_V2 = downcall("sqlite3_prepare_v2",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
    private static final MethodHandle MH_STEP = downcall("sqlite3_step",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
    private static final MethodHandle MH_FINALIZE = downcall("sqlite3_finalize",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
    private static final MethodHandle MH_BIND_TEXT = downcall("sqlite3_bind_text",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
    private static final MethodHandle MH_BIND_INT64 = downcall("sqlite3_bind_int64",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));
    private static final MethodHandle MH_BIND_NULL = downcall("sqlite3_bind_null",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
    private static final MethodHandle MH_COLUMN_COUNT = downcall("sqlite3_column_count",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
    private static final MethodHandle MH_COLUMN_TYPE = downcall("sqlite3_column_type",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
    private static final MethodHandle MH_COLUMN_NAME = downcall("sqlite3_column_name",
            FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
    private static final MethodHandle MH_COLUMN_TEXT = downcall("sqlite3_column_text",
            FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
    private static final MethodHandle MH_COLUMN_INT64 = downcall("sqlite3_column_int64",
            FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
    private static final MethodHandle MH_LAST_INSERT_ROWID = downcall("sqlite3_last_insert_rowid",
            FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS));
    private static final MethodHandle MH_CHANGES = downcall("sqlite3_changes",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
    private static final MethodHandle MH_ERRMSG = downcall("sqlite3_errmsg",
            FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
    private static final MethodHandle MH_FREE = downcall("sqlite3_free",
            FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));

    private static MethodHandle downcall(String name, FunctionDescriptor desc) {
        return LINKER.downcallHandle(LIB.find(name).orElseThrow(() -> new UnsatisfiedLinkError("Missing symbol: " + name)), desc);
    }

    private final MemorySegment db;
    private boolean closed = false;

    public SqliteNative(Path dbPath) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment pathSeg = arena.allocateFrom(dbPath.toAbsolutePath().toString(), StandardCharsets.UTF_8);
            MemorySegment dbPtr = arena.allocate(ValueLayout.ADDRESS);
            int rc = (int) MH_OPEN.invokeExact(pathSeg, dbPtr);
            MemorySegment handle = dbPtr.get(ValueLayout.ADDRESS, 0);
            if (rc != SQLITE_OK) {
                String msg = handle.address() != 0 ? readErrMsg(handle) : ("sqlite3_open failed with code " + rc);
                if (handle.address() != 0) {
                    int ignored = (int) MH_CLOSE.invokeExact(handle);
                }
                throw new RuntimeException("Unable to open SQLite database: " + msg);
            }
            this.db = handle;
            exec("PRAGMA foreign_keys = ON;");
            exec("PRAGMA busy_timeout = 5000;");
            exec("PRAGMA journal_mode = WAL;");
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable t) {
            throw new RuntimeException("Failed to initialize SQLite", t);
        }
    }

    public synchronized void exec(String sql) {
        ensureOpen();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment sqlSeg = arena.allocateFrom(sql, StandardCharsets.UTF_8);
            MemorySegment errPtr = arena.allocate(ValueLayout.ADDRESS);
            errPtr.set(ValueLayout.ADDRESS, 0, MemorySegment.NULL);
            int rc = (int) MH_EXEC.invokeExact(db, sqlSeg, MemorySegment.NULL, MemorySegment.NULL, errPtr);
            if (rc != SQLITE_OK) {
                MemorySegment errSeg = errPtr.get(ValueLayout.ADDRESS, 0);
                String msg = errSeg.address() != 0 ? errSeg.reinterpret(4096).getString(0, StandardCharsets.UTF_8) : readErrMsg(db);
                if (errSeg.address() != 0) {
                    MH_FREE.invokeExact(errSeg);
                }
                throw new RuntimeException("SQLite exec failed (" + rc + "): " + msg);
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable t) {
            throw new RuntimeException("SQLite exec error", t);
        }
    }

    public synchronized List<Map<String, Object>> query(String sql, Object... params) {
        ensureOpen();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment stmt = prepare(arena, sql, params);
            try {
                int colCount = (int) MH_COLUMN_COUNT.invokeExact(stmt);
                String[] colNames = new String[colCount];
                for (int i = 0; i < colCount; i++) {
                    MemorySegment namePtr = (MemorySegment) MH_COLUMN_NAME.invokeExact(stmt, i);
                    colNames[i] = namePtr.reinterpret(1024).getString(0, StandardCharsets.UTF_8);
                }

                List<Map<String, Object>> rows = new ArrayList<>();
                while (true) {
                    int rc = (int) MH_STEP.invokeExact(stmt);
                    if (rc == SQLITE_ROW) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        for (int i = 0; i < colCount; i++) {
                            int type = (int) MH_COLUMN_TYPE.invokeExact(stmt, i);
                            if (type == SQLITE_NULL) {
                                row.put(colNames[i], null);
                            } else if (type == SQLITE_INTEGER) {
                                long val = (long) MH_COLUMN_INT64.invokeExact(stmt, i);
                                row.put(colNames[i], val);
                            } else if (type == SQLITE_FLOAT) {
                                MemorySegment txtPtr = (MemorySegment) MH_COLUMN_TEXT.invokeExact(stmt, i);
                                String s = txtPtr.reinterpret(1024).getString(0, StandardCharsets.UTF_8);
                                row.put(colNames[i], Double.parseDouble(s));
                            } else {
                                MemorySegment txtPtr = (MemorySegment) MH_COLUMN_TEXT.invokeExact(stmt, i);
                                if (txtPtr.address() == 0) {
                                    row.put(colNames[i], null);
                                } else {
                                    row.put(colNames[i], txtPtr.reinterpret(1024L * 1024L).getString(0, StandardCharsets.UTF_8));
                                }
                            }
                        }
                        rows.add(row);
                    } else if (rc == SQLITE_DONE) {
                        break;
                    } else {
                        throw new RuntimeException("SQLite step failed (" + rc + "): " + readErrMsg(db));
                    }
                }
                return rows;
            } finally {
                int ignored = (int) MH_FINALIZE.invokeExact(stmt);
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable t) {
            throw new RuntimeException("SQLite query error", t);
        }
    }

    public synchronized Map<String, Object> queryOne(String sql, Object... params) {
        List<Map<String, Object>> rows = query(sql, params);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public synchronized long insert(String sql, Object... params) {
        executeUpdate(sql, params);
        try {
            return (long) MH_LAST_INSERT_ROWID.invokeExact(db);
        } catch (Throwable t) {
            throw new RuntimeException("Failed to fetch last_insert_rowid", t);
        }
    }

    public synchronized int executeUpdate(String sql, Object... params) {
        ensureOpen();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment stmt = prepare(arena, sql, params);
            try {
                int rc = (int) MH_STEP.invokeExact(stmt);
                if (rc != SQLITE_DONE && rc != SQLITE_ROW) {
                    throw new RuntimeException("SQLite update failed (" + rc + "): " + readErrMsg(db));
                }
                return (int) MH_CHANGES.invokeExact(db);
            } finally {
                int ignored = (int) MH_FINALIZE.invokeExact(stmt);
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable t) {
            throw new RuntimeException("SQLite update error", t);
        }
    }

    public synchronized <T> T inTransaction(SqlTransaction<T> fn) {
        exec("BEGIN IMMEDIATE;");
        try {
            T result = fn.run(this);
            exec("COMMIT;");
            return result;
        } catch (RuntimeException e) {
            try { exec("ROLLBACK;"); } catch (RuntimeException ignored) {}
            throw e;
        } catch (Exception e) {
            try { exec("ROLLBACK;"); } catch (RuntimeException ignored) {}
            throw new RuntimeException(e);
        }
    }

    @FunctionalInterface
    public interface SqlTransaction<T> {
        T run(SqliteNative db) throws Exception;
    }

    private MemorySegment prepare(Arena arena, String sql, Object... params) throws Throwable {
        byte[] sqlBytes = sql.getBytes(StandardCharsets.UTF_8);
        MemorySegment sqlSeg = arena.allocate(sqlBytes.length + 1L);
        MemorySegment.copy(sqlBytes, 0, sqlSeg, ValueLayout.JAVA_BYTE, 0, sqlBytes.length);
        sqlSeg.set(ValueLayout.JAVA_BYTE, sqlBytes.length, (byte) 0);

        MemorySegment stmtPtr = arena.allocate(ValueLayout.ADDRESS);
        int rc = (int) MH_PREPARE_V2.invokeExact(db, sqlSeg, sqlBytes.length, stmtPtr, MemorySegment.NULL);
        if (rc != SQLITE_OK) {
            throw new RuntimeException("SQLite prepare failed (" + rc + "): " + readErrMsg(db) + " | SQL: " + sql);
        }
        MemorySegment stmt = stmtPtr.get(ValueLayout.ADDRESS, 0);
        try {
            for (int i = 0; i < params.length; i++) {
                int idx = i + 1;
                Object p = params[i];
                int brc;
                if (p == null) {
                    brc = (int) MH_BIND_NULL.invokeExact(stmt, idx);
                } else if (p instanceof Integer iv) {
                    brc = (int) MH_BIND_INT64.invokeExact(stmt, idx, iv.longValue());
                } else if (p instanceof Long lv) {
                    brc = (int) MH_BIND_INT64.invokeExact(stmt, idx, lv.longValue());
                } else if (p instanceof Boolean bv) {
                    brc = (int) MH_BIND_INT64.invokeExact(stmt, idx, bv ? 1L : 0L);
                } else {
                    byte[] bytes = p.toString().getBytes(StandardCharsets.UTF_8);
                    MemorySegment valSeg = arena.allocate(Math.max(1, bytes.length + 1));
                    if (bytes.length > 0) {
                        MemorySegment.copy(bytes, 0, valSeg, ValueLayout.JAVA_BYTE, 0, bytes.length);
                    }
                    valSeg.set(ValueLayout.JAVA_BYTE, bytes.length, (byte) 0);
                    brc = (int) MH_BIND_TEXT.invokeExact(stmt, idx, valSeg, bytes.length, SQLITE_TRANSIENT);
                }
                if (brc != SQLITE_OK) {
                    throw new RuntimeException("SQLite bind failed at param " + idx + " (" + brc + "): " + readErrMsg(db));
                }
            }
            return stmt;
        } catch (Throwable t) {
            int ignored = (int) MH_FINALIZE.invokeExact(stmt);
            throw t;
        }
    }

    private String readErrMsg(MemorySegment dbHandle) {
        try {
            MemorySegment msgPtr = (MemorySegment) MH_ERRMSG.invokeExact(dbHandle);
            if (msgPtr.address() == 0) {
                return "Unknown SQLite error";
            }
            return msgPtr.reinterpret(4096).getString(0, StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "Unknown SQLite error";
        }
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("Database connection is closed");
        }
    }

    @Override
    public synchronized void close() {
        if (!closed) {
            closed = true;
            try {
                int ignored = (int) MH_CLOSE.invokeExact(db);
            } catch (Throwable ignored) {
            }
        }
    }
}
