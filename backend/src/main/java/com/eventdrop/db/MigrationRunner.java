package com.eventdrop.db;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;

/**
 * Versioned schema migrations. Files live in resources/db/migration and are listed (in order) in index.txt.
 * Applied versions are recorded in like_schema_versions so each runs exactly once.
 */
public final class MigrationRunner {
    private MigrationRunner() {}

    public static void migrate() throws Exception {
        Db.exec("""
                CREATE TABLE IF NOT EXISTS like_schema_versions (
                    id            BIGSERIAL    PRIMARY KEY,
                    version       VARCHAR(20)  NOT NULL UNIQUE,
                    script        VARCHAR(200) NOT NULL,
                    date_created  TIMESTAMP    NOT NULL DEFAULT NOW(),
                    date_updated  TIMESTAMP    NOT NULL DEFAULT NOW()
                )""");

        for (String script : readLines("/db/migration/index.txt")) {
            String version = script.substring(0, script.indexOf("__"));
            if (Db.scalar("SELECT COUNT(*) FROM like_schema_versions WHERE version = ?", version) > 0) continue;

            String sql = readResource("/db/migration/" + script);
            try (Connection c = Db.getConnection()) {
                c.setAutoCommit(false);
                try (Statement st = c.createStatement()) {
                    st.execute(sql);
                    try (var ps = c.prepareStatement("INSERT INTO like_schema_versions (version, script) VALUES (?, ?)")) {
                        ps.setString(1, version);
                        ps.setString(2, script);
                        ps.executeUpdate();
                    }
                    c.commit();
                    System.out.println("[db] Applied migration " + script);
                } catch (Exception e) {
                    c.rollback();
                    throw new IllegalStateException("Migration " + script + " failed: " + e.getMessage(), e);
                }
            }
        }
    }

    private static List<String> readLines(String resource) throws Exception {
        try (InputStream in = MigrationRunner.class.getResourceAsStream(resource)) {
            if (in == null) throw new IllegalStateException("Missing " + resource);
            return new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)).lines()
                    .map(String::trim).filter(l -> !l.isEmpty() && !l.startsWith("#")).toList();
        }
    }

    private static String readResource(String resource) throws Exception {
        try (InputStream in = MigrationRunner.class.getResourceAsStream(resource)) {
            if (in == null) throw new IllegalStateException("Missing " + resource);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
