package com.fishscience.auth;

import com.fishscience.persistence.MySqlDatabase;

import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

public final class MySqlAccountRepository implements AccountRepository {
    private final MySqlDatabase database;

    public MySqlAccountRepository(MySqlDatabase database) {
        this.database = database;
    }

    @Override
    public Optional<Account> find(String username) throws IOException {
        try (Connection connection = database.connect();
             PreparedStatement query = connection.prepareStatement("""
                     SELECT username, display_name, account_role, iterations, password_salt, password_hash
                     FROM app_account WHERE username = ?
                     """)) {
            query.setString(1, username);
            try (ResultSet row = query.executeQuery()) {
                if (!row.next()) {
                    return Optional.empty();
                }
                return Optional.of(Account.stored(row.getString(1), row.getString(2),
                        Role.valueOf(row.getString(3)), row.getInt(4), row.getString(5), row.getString(6)));
            }
        } catch (SQLException ex) {
            throw MySqlDatabase.failure("Could not query MySQL account", ex);
        } catch (IllegalArgumentException ex) {
            throw new IOException("Invalid MySQL account record", ex);
        }
    }

    /** Inserts accounts within the caller's initialization transaction. */
    public static void insert(Connection connection, List<Account> accounts) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO app_account (username, display_name, account_role, iterations, password_salt, password_hash)
                VALUES (?, ?, ?, ?, ?, ?)
                """)) {
            for (Account account : accounts) {
                insert.setString(1, account.username());
                insert.setString(2, account.displayName());
                insert.setString(3, account.role().name());
                insert.setInt(4, account.iterations());
                insert.setString(5, account.encodedSalt());
                insert.setString(6, account.encodedHash());
                insert.addBatch();
            }
            insert.executeBatch();
        }
    }
}
