package com.fishscience.persistence;

import com.fishscience.model.FishPhoto;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

public final class MySqlPhotoRepository implements PhotoRepository {
    private final MySqlDatabase database;

    public MySqlPhotoRepository(MySqlDatabase database) { this.database = database; }

    @Override
    public Optional<FishPhoto> find(String fishId, String scientificName) throws IOException {
        try (Connection connection = database.connect();
             PreparedStatement query = connection.prepareStatement("""
                     SELECT fish_id, scientific_name, mime_type, image_bytes, source_page, image_url,
                            author_name, license_name, license_url, caption, sha256
                     FROM fish_photo WHERE fish_key = ?
                     """)) {
            query.setString(1, fishId.toLowerCase(Locale.ROOT));
            try (ResultSet row = query.executeQuery()) {
                if (!row.next() || !row.getString(2).equals(scientificName)) {
                    return Optional.empty();
                }
                FishPhoto photo = new FishPhoto(row.getString(1), row.getString(2), row.getString(3),
                        row.getBytes(4), row.getString(5), row.getString(6), row.getString(7),
                        row.getString(8), row.getString(9), row.getString(10));
                if (!photo.sha256().equals(row.getString(11))) {
                    throw new IOException("Photo checksum mismatch");
                }
                return Optional.of(photo);
            }
        } catch (SQLException ex) {
            // Older databases remain readable until the additive migration is applied.
            if ("42S02".equals(ex.getSQLState())) { return Optional.empty(); }
            throw MySqlDatabase.failure("Could not read MySQL photo", ex);
        } catch (IllegalArgumentException ex) {
            throw new IOException("Invalid stored photo", ex);
        }
    }

    /** All photos are verified before entering a single atomic import transaction. */
    public void putAll(List<FishPhoto> photos) throws IOException {
        Set<String> identifiers = new HashSet<>();
        for (FishPhoto photo : photos) {
            if (!identifiers.add(photo.fishId().toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("Duplicate photo fish id");
            }
        }
        try (Connection connection = database.connect()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement lock = connection.prepareStatement(
                        "SELECT revision FROM state_revision WHERE singleton=1 FOR UPDATE");
                     ResultSet row = lock.executeQuery()) {
                    if (!row.next()) { throw new IOException("Initialize the business database before importing photos"); }
                }
                try (PreparedStatement fish = connection.prepareStatement(
                        "SELECT fish_id, scientific_name FROM fish");
                     ResultSet rows = fish.executeQuery()) {
                    Set<String> available = new HashSet<>();
                    while (rows.next()) {
                        available.add(rows.getString(1).toLowerCase(Locale.ROOT) + "\n" + rows.getString(2));
                    }
                    for (FishPhoto photo : photos) {
                        if (!available.contains(photo.fishId().toLowerCase(Locale.ROOT) + "\n" + photo.scientificName())) {
                            throw new IOException("Photo species does not match an existing fish: " + photo.fishId());
                        }
                    }
                }
                try (PreparedStatement delete = connection.prepareStatement("DELETE FROM fish_photo WHERE fish_key=?");
                     PreparedStatement insert = connection.prepareStatement("""
                             INSERT INTO fish_photo (fish_key, fish_id, scientific_name, mime_type, image_bytes,
                                 source_page, image_url, author_name, license_name, license_url, caption, sha256, imported_at)
                             VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                             """)) {
                    for (FishPhoto photo : photos) {
                        String key = photo.fishId().toLowerCase(Locale.ROOT);
                        delete.setString(1, key);
                        delete.executeUpdate();
                        insert.setString(1, key);
                        insert.setString(2, photo.fishId());
                        insert.setString(3, photo.scientificName());
                        insert.setString(4, photo.mimeType());
                        insert.setBytes(5, photo.content());
                        insert.setString(6, photo.sourcePage());
                        insert.setString(7, photo.imageUrl());
                        insert.setString(8, photo.author());
                        insert.setString(9, photo.license());
                        insert.setString(10, photo.licenseUrl());
                        insert.setString(11, photo.caption());
                        insert.setString(12, photo.sha256());
                        insert.setString(13, Instant.now().toString());
                        insert.executeUpdate();
                    }
                }
                connection.commit();
            } catch (SQLException | IOException | RuntimeException ex) {
                try { connection.rollback(); } catch (SQLException rollback) { ex.addSuppressed(rollback); }
                throw ex;
            }
        } catch (SQLException ex) {
            throw MySqlDatabase.failure("Could not import MySQL photos", ex);
        }
    }
}
