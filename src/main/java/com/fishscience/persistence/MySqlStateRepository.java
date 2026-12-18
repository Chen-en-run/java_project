package com.fishscience.persistence;

import com.fishscience.auth.Account;
import com.fishscience.auth.MySqlAccountRepository;
import com.fishscience.model.Fish;

import java.io.IOException;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class MySqlStateRepository implements StateRepository {
    private final Connection connection;

    private MySqlStateRepository(Connection connection) {
        this.connection = connection;
    }

    public static MySqlStateRepository open(MySqlDatabase database) throws IOException {
        MySqlStateRepository repository = new MySqlStateRepository(lock(database));
        try {
            repository.snapshot();
            return repository;
        } catch (IOException | RuntimeException ex) {
            try {
                repository.close();
            } catch (IOException cleanup) {
                ex.addSuppressed(cleanup);
            }
            throw ex;
        }
    }

    /** Seeds or migrates an empty schema, preserving the starting revision and existing account hashes. */
    public static void initialize(MySqlDatabase database, RepositoryState initial, List<Account> accounts)
            throws IOException {
        if (accounts.isEmpty()) {
            throw new IllegalArgumentException("At least one initial account is required");
        }
        try (Connection connection = lock(database);
             Statement statement = connection.createStatement()) {
            try {
                try (ResultSet occupied = statement.executeQuery("""
                        SELECT EXISTS (SELECT 1 FROM state_revision)
                            OR EXISTS (SELECT 1 FROM fish)
                            OR EXISTS (SELECT 1 FROM fish_comment)
                            OR EXISTS (SELECT 1 FROM operation_audit)
                            OR EXISTS (SELECT 1 FROM app_account)
                        """)) {
                    occupied.next();
                    if (occupied.getBoolean(1)) {
                        throw new IOException("MySQL schema is already initialized or contains data");
                    }
                }
                writeRows(connection, initial);
                MySqlAccountRepository.insert(connection, accounts);
                try (PreparedStatement insert =
                             connection.prepareStatement("INSERT INTO state_revision VALUES (1, ?)")) {
                    insert.setLong(1, initial.revision());
                    insert.executeUpdate();
                }
                connection.commit();
            } catch (SQLException | IOException | RuntimeException ex) {
                rollback(connection, ex);
                throw ex;
            }
        } catch (SQLException ex) {
            throw MySqlDatabase.failure("Could not initialize MySQL state", ex);
        }
    }

    @Override
    public synchronized RepositoryState snapshot() throws IOException {
        try {
            try (Statement statement = connection.createStatement()) {
                long revision = revision(statement, false);
                var state = new RepositoryState(revision, readFish(statement), readComments(statement),
                        readAudit(statement));
                connection.commit();
                return state;
            }
        } catch (SQLException ex) {
            rollback(connection, ex);
            throw MySqlDatabase.failure("Could not read MySQL state", ex);
        } catch (IOException | IllegalArgumentException ex) {
            rollback(connection, ex);
            throw new IOException("Could not read MySQL state: " + ex.getMessage(), ex);
        }
    }

    @Override
    public synchronized RepositoryState commit(long expectedRevision, RepositoryState candidate)
            throws IOException {
        if (candidate.revision() != expectedRevision) {
            throw new IllegalArgumentException("candidate revision must equal expectedRevision");
        }
        if (expectedRevision == Long.MAX_VALUE) {
            throw new IOException("Revision limit reached");
        }
        var next = new RepositoryState(expectedRevision + 1, candidate.fishes(), candidate.comments(),
                candidate.auditEntries());
        try (Statement statement = connection.createStatement()) {
            long current = revision(statement, true);
            if (current != expectedRevision) {
                throw new RevisionConflictException(expectedRevision, current);
            }
            statement.executeUpdate("DELETE FROM fish_comment");
            statement.executeUpdate("DELETE FROM fish");
            statement.executeUpdate("DELETE FROM operation_audit");
            writeRows(connection, next);
            try (PreparedStatement update =
                         connection.prepareStatement("UPDATE state_revision SET revision = ? WHERE singleton = 1")) {
                update.setLong(1, next.revision());
                update.executeUpdate();
            }
            connection.commit();
            return next;
        } catch (SQLException ex) {
            rollback(connection, ex);
            throw MySqlDatabase.failure("Could not commit MySQL state", ex);
        } catch (IOException | RuntimeException ex) {
            rollback(connection, ex);
            throw ex;
        }
    }

    private static Connection lock(MySqlDatabase database) throws IOException {
        Connection connection = null;
        try {
            connection = database.connect();
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery(
                         "SELECT GET_LOCK(SHA2(CONCAT('fishscience:', LOWER(DATABASE())), 256), 0)")) {
                if (!result.next() || result.getInt(1) != 1) {
                    throw new IOException("MySQL schema is already in use by another FishScience server");
                }
            }
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            return connection;
        } catch (SQLException | IOException ex) {
            if (connection != null) {
                try {
                    connection.close();
                } catch (SQLException cleanup) {
                    ex.addSuppressed(cleanup);
                }
            }
            if (ex instanceof IOException io) {
                throw io;
            }
            throw MySqlDatabase.failure("Could not open MySQL storage", (SQLException) ex);
        }
    }

    private static long revision(Statement statement, boolean forUpdate) throws SQLException, IOException {
        String query = "SELECT revision FROM state_revision WHERE singleton = 1";
        try (ResultSet row = statement.executeQuery(forUpdate ? query + " FOR UPDATE" : query)) {
            if (!row.next()) {
                throw new IOException("MySQL state is uninitialized; use --init-accounts or --migrate-files");
            }
            return row.getLong(1);
        }
    }

    private static List<Fish> readFish(Statement statement) throws SQLException {
        List<Fish> fishes = new ArrayList<>();
        try (ResultSet row = statement.executeQuery("""
                SELECT fish_id, name_cn, scientific_name, family, habitat, max_length_cm, source_ref, description
                FROM fish ORDER BY sort_index
                """)) {
            while (row.next()) {
                String length = row.getString(6);
                fishes.add(new Fish(row.getString(1), row.getString(2), row.getString(3), row.getString(4),
                        row.getString(5), length == null ? null : new BigDecimal(length),
                        row.getString(7), row.getString(8)));
            }
        }
        return fishes;
    }

    private static List<StoredComment> readComments(Statement statement) throws SQLException {
        List<StoredComment> comments = new ArrayList<>();
        try (ResultSet row = statement.executeQuery("""
                SELECT comment_id, fish_id, author_name, author_role, created_at, comment_text
                FROM fish_comment ORDER BY sort_index
                """)) {
            while (row.next()) {
                comments.add(new StoredComment(row.getString(1), row.getString(2), row.getString(3),
                        row.getString(4), row.getString(5), row.getString(6)));
            }
        }
        return comments;
    }

    private static List<StoredAuditEntry> readAudit(Statement statement) throws SQLException {
        List<StoredAuditEntry> audit = new ArrayList<>();
        try (ResultSet row = statement.executeQuery("""
                SELECT created_at, username, action_name, detail FROM operation_audit ORDER BY sort_index
                """)) {
            while (row.next()) {
                audit.add(new StoredAuditEntry(row.getString(1), row.getString(2), row.getString(3),
                        row.getString(4)));
            }
        }
        return audit;
    }

    private static void writeRows(Connection connection, RepositoryState state) throws SQLException {
        Map<String, Integer> fishPositions = new HashMap<>();
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO fish (sort_index, fish_id, name_cn, scientific_name, family, habitat,
                                  max_length_cm, source_ref, description) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """)) {
            for (int index = 0; index < state.fishes().size(); index++) {
                Fish fish = state.fishes().get(index);
                fishPositions.put(StateValidation.key(fish.getId()), index);
                insert.setInt(1, index);
                insert.setString(2, fish.getId());
                insert.setString(3, fish.getNameCn());
                insert.setString(4, fish.getScientificName());
                insert.setString(5, fish.getFamily());
                insert.setString(6, fish.getHabitat());
                BigDecimal length = fish.getMaxLengthCm();
                insert.setString(7, length == null ? null : length.toString());
                insert.setString(8, fish.getSourceRef());
                insert.setString(9, fish.getDescription());
                insert.addBatch();
            }
            insert.executeBatch();
        }
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO fish_comment (sort_index, fish_index, comment_id, fish_id, author_name,
                                          author_role, created_at, comment_text) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """)) {
            for (int index = 0; index < state.comments().size(); index++) {
                StoredComment comment = state.comments().get(index);
                insert.setInt(1, index);
                insert.setInt(2, fishPositions.get(StateValidation.key(comment.fishId())));
                insert.setString(3, comment.id());
                insert.setString(4, comment.fishId());
                insert.setString(5, comment.author());
                insert.setString(6, comment.role());
                insert.setString(7, comment.createdAt());
                insert.setString(8, comment.text());
                insert.addBatch();
            }
            insert.executeBatch();
        }
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO operation_audit (sort_index, created_at, username, action_name, detail)
                VALUES (?, ?, ?, ?, ?)
                """)) {
            for (int index = 0; index < state.auditEntries().size(); index++) {
                StoredAuditEntry entry = state.auditEntries().get(index);
                insert.setInt(1, index);
                insert.setString(2, entry.time());
                insert.setString(3, entry.user());
                insert.setString(4, entry.action());
                insert.setString(5, entry.detail());
                insert.addBatch();
            }
            insert.executeBatch();
        }
    }

    private static void rollback(Connection connection, Throwable failure) {
        try {
            connection.rollback();
        } catch (SQLException ex) {
            failure.addSuppressed(ex);
            try {
                connection.close();
            } catch (SQLException cleanup) {
                failure.addSuppressed(cleanup);
            }
        }
    }

    @Override
    public synchronized void close() throws IOException {
        try {
            connection.close();
        } catch (SQLException ex) {
            throw MySqlDatabase.failure("Could not close MySQL storage", ex);
        }
    }
}
