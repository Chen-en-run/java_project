package com.fishscience.persistence;

import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;

/** JDBC configuration shared by the application state and account repositories. */
public final class MySqlDatabase {
    private final String url;
    private final Properties properties;

    private MySqlDatabase(String url, Properties properties) {
        this.url = url;
        this.properties = properties;
    }

    public static MySqlDatabase fromEnvironment() {
        String url = System.getenv("FISHSCIENCE_MYSQL_URL");
        String user = System.getenv("FISHSCIENCE_MYSQL_USER");
        String password = System.getenv("FISHSCIENCE_MYSQL_PASSWORD");
        if (url == null || !url.matches("jdbc:mysql://[a-zA-Z0-9.-]+(?::[0-9]{1,5})?/[a-zA-Z0-9_]{1,64}")
                || user == null || user.isBlank() || password == null || password.isBlank()) {
            throw new IllegalArgumentException("Set FISHSCIENCE_MYSQL_URL (jdbc:mysql://host:port/schema), "
                    + "FISHSCIENCE_MYSQL_USER and FISHSCIENCE_MYSQL_PASSWORD");
        }
        Properties properties = new Properties();
        properties.setProperty("user", user);
        properties.setProperty("password", password);
        properties.setProperty("sslMode", "REQUIRED");
        properties.setProperty("characterEncoding", "UTF-8");
        properties.setProperty("connectionCollation", "utf8mb4_0900_ai_ci");
        properties.setProperty("connectTimeout", "5000");
        properties.setProperty("socketTimeout", "10000");
        return new MySqlDatabase(url, properties);
    }

    public Connection connect() throws SQLException {
        return DriverManager.getConnection(url, properties);
    }

    public static IOException failure(String operation, SQLException cause) {
        String hint = "08001".equals(cause.getSQLState()) && cause.getMessage() != null
                && cause.getMessage().startsWith("No suitable driver")
                ? "; add MySQL Connector/J to the Java classpath" : "";
        return new IOException(operation + " (SQLState " + cause.getSQLState() + ", code "
                + cause.getErrorCode() + ")" + hint, cause);
    }
}
