package com.scc.dao;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

public class DatabaseConnection {
    private static final String DB_URL = "jdbc:sqlite:" + Path.of("loan_savings.db").toAbsolutePath();
    private static boolean schemaChecked = false;

    public static Connection getConnection() throws SQLException {
        Connection conn = DriverManager.getConnection(DB_URL);
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("PRAGMA foreign_keys = ON;");
        }
        if (!schemaChecked) {
            ensureSchema(conn);
            schemaChecked = true;
        }
        return conn;
    }

    private static void ensureSchema(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT name FROM sqlite_master WHERE type='table' AND name='users';")) {
            if (rs.next()) {
                return;
            }
        }
        InputStream is = DatabaseConnection.class.getResourceAsStream("/db/schema.sql");
        if (is == null) {
            throw new SQLException("Missing /db/schema.sql in src/main/resources/db/schema.sql");
        }
        try {
            String rawSql = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            String cleaned = rawSql.replaceAll("(?m)^--.*$", "");
            try (Statement stmt = conn.createStatement()) {
                for (String sql : cleaned.split(";")) {
                    String trimmed = sql.trim();
                    if (!trimmed.isEmpty()) {
                        stmt.execute(trimmed);
                    }
                }
            }
        } catch (Exception e) {
            throw new SQLException("Failed running /db/schema.sql: " + e.getMessage(), e);
        }
    }
}