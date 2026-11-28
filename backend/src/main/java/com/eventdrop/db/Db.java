package com.eventdrop.db;

import com.eventdrop.config.AppConfig;
import com.eventdrop.utils.Utils;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreArrayList;
import ke.co.skyworld.smp.query_manager.beans.FlexicoreHashMap;
import ke.co.skyworld.smp.query_manager.beans.TransactionWrapper;
import org.postgresql.util.PGobject;

import java.sql.*;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Thin JDBC layer over a HikariCP pool (configured from conf.xml SLING_RING).
 *
 * - select / selectOne / execute return {@link TransactionWrapper}s (Flexicore convention).
 * - list / one / exec / scalar throw {@link DbException} and are used inside services.
 * - {@link #tx(TxWork)} runs a unit of work in a single transaction; helpers called inside it share the connection.
 *
 * TIMESTAMP columns are stored in UTC and returned as ISO-8601 strings ("2026-11-28T10:00:00Z").
 */
public final class Db {
    private static HikariDataSource ds;
    private static final ThreadLocal<Connection> TX = new ThreadLocal<>();

    private Db() {}

    public static void init() {
        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl(AppConfig.getDbUrl());
        cfg.setUsername(AppConfig.dbUser);
        cfg.setPassword(AppConfig.dbPassword);
        cfg.setMinimumIdle(Math.min(AppConfig.poolInitial, AppConfig.poolMax));
        cfg.setMaximumPoolSize(AppConfig.poolMax);
        cfg.setConnectionTimeout(Math.max(AppConfig.poolConnTimeoutMs, 1000));
        cfg.setIdleTimeout(AppConfig.poolIdleTimeoutMs);
        cfg.setKeepaliveTime(Math.min(AppConfig.poolKeepaliveMs, 25 * 60_000L)); // must stay below maxLifetime (30 min)
        cfg.setConnectionInitSql("SET TIME ZONE 'UTC'");
        cfg.setPoolName("sling-ring");
        ds = new HikariDataSource(cfg);
    }

    public static void close() { if (ds != null) ds.close(); }

    public static Connection getConnection() throws SQLException { return ds.getConnection(); }

    // ------------------------------------------------------------------ wrapper API
    public static TransactionWrapper<FlexicoreArrayList> select(String sql, Object... args) {
        TransactionWrapper<FlexicoreArrayList> w = new TransactionWrapper<>();
        try {
            w.setData(list(sql, args));
            w.addQueryExecuted(sql);
        } catch (DbException e) {
            w.setHasErrors(true);
            w.addError("A database error occurred");
            w.addErrorStackTrace(e.getMessage());
            w.setStatusCode(500);
        }
        return w;
    }

    public static TransactionWrapper<FlexicoreHashMap> selectOne(String sql, Object... args) {
        TransactionWrapper<FlexicoreHashMap> w = new TransactionWrapper<>();
        try {
            w.setData(one(sql, args));
            w.addQueryExecuted(sql);
        } catch (DbException e) {
            w.setHasErrors(true);
            w.addError("A database error occurred");
            w.addErrorStackTrace(e.getMessage());
            w.setStatusCode(500);
        }
        return w;
    }

    public static TransactionWrapper<Integer> execute(String sql, Object... args) {
        TransactionWrapper<Integer> w = new TransactionWrapper<>();
        try {
            w.setData(exec(sql, args));
            w.addQueryExecuted(sql);
        } catch (DbException e) {
            w.setHasErrors(true);
            w.addError("A database error occurred");
            w.addErrorStackTrace(e.getMessage());
            w.setStatusCode(500);
        }
        return w;
    }

    // ------------------------------------------------------------------ throwing API
    public static FlexicoreArrayList list(String sql, Object... args) {
        return run(sql, args, ps -> {
            try (ResultSet rs = ps.executeQuery()) { return toList(rs); }
        });
    }

    /** First row or null. */
    public static FlexicoreHashMap one(String sql, Object... args) {
        FlexicoreArrayList rows = list(sql, args);
        return rows.getRecord(0);
    }

    public static int exec(String sql, Object... args) {
        return run(sql, args, PreparedStatement::executeUpdate);
    }

    /** First column of the first row as long (0 if none/null). */
    public static long scalar(String sql, Object... args) {
        return run(sql, args, ps -> {
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return 0L;
                Object o = rs.getObject(1);
                return o == null ? 0L : ((Number) o).longValue();
            }
        });
    }

    public interface TxWork<T> { T run() throws Exception; }

    public static <T> T tx(TxWork<T> work) {
        if (TX.get() != null) {
            try { return work.run(); }
            catch (RuntimeException e) { throw e; }
            catch (Exception e) { throw new DbException(e.getMessage(), e); }
        }
        try (Connection c = getConnection()) {
            c.setAutoCommit(false);
            TX.set(c);
            try {
                T out = work.run();
                c.commit();
                return out;
            } catch (Exception e) {
                c.rollback();
                if (e instanceof RuntimeException re) throw re;
                throw new DbException(e.getMessage(), e);
            } finally {
                TX.remove();
                c.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new DbException(e.getMessage(), e);
        }
    }

    // ------------------------------------------------------------------ internals
    private interface PsWork<T> { T apply(PreparedStatement ps) throws SQLException; }

    private static <T> T run(String sql, Object[] args, PsWork<T> work) {
        if (AppConfig.showSql) System.out.println("[sql] " + sql);
        Connection txConn = TX.get();
        try {
            if (txConn != null) {
                try (PreparedStatement ps = txConn.prepareStatement(sql)) {
                    bind(ps, args);
                    return work.apply(ps);
                }
            }
            try (Connection c = getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
                bind(ps, args);
                return work.apply(ps);
            }
        } catch (SQLException e) {
            throw new DbException(e.getMessage() + " [SQL: " + sql + "]", e);
        }
    }

    private static void bind(PreparedStatement ps, Object[] args) throws SQLException {
        if (args == null) return;
        for (int i = 0; i < args.length; i++) {
            Object a = args[i];
            int idx = i + 1;
            if (a == null) ps.setNull(idx, Types.NULL);
            else if (a instanceof LocalDateTime t) ps.setTimestamp(idx, Timestamp.valueOf(t));
            else if (a instanceof Instant t) ps.setTimestamp(idx, Timestamp.valueOf(LocalDateTime.ofInstant(t, ZoneOffset.UTC)));
            else if (a instanceof Enum<?> e) ps.setString(idx, e.name());
            else ps.setObject(idx, a);
        }
    }

    private static FlexicoreArrayList toList(ResultSet rs) throws SQLException {
        FlexicoreArrayList out = new FlexicoreArrayList();
        ResultSetMetaData md = rs.getMetaData();
        int cols = md.getColumnCount();
        while (rs.next()) {
            FlexicoreHashMap row = new FlexicoreHashMap(md.getTableName(1));
            for (int i = 1; i <= cols; i++) {
                Object v = rs.getObject(i);
                if (v instanceof Timestamp ts) v = Utils.isoUtc(ts.toLocalDateTime());
                else if (v instanceof PGobject pg) v = pg.getValue();
                row.put(md.getColumnLabel(i), v);
            }
            out.add(row);
        }
        return out;
    }

    public static class DbException extends RuntimeException {
        public DbException(String msg, Throwable cause) { super(msg, cause); }
    }
}
