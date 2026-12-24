package com.fishscience.server;

import com.fishscience.auth.Account;
import com.fishscience.auth.AuthService;
import com.fishscience.auth.MySqlAccountRepository;
import com.fishscience.auth.Role;
import com.fishscience.client.BackendClient;
import com.fishscience.client.BackendRemoteException;
import com.fishscience.exchange.FileBackupStore;
import com.fishscience.model.FishPhoto;
import com.fishscience.persistence.MySqlDatabase;
import com.fishscience.persistence.MySqlPhotoRepository;
import com.fishscience.persistence.MySqlStateRepository;
import com.fishscience.persistence.RepositoryState;
import com.fishscience.protocol.PhotoCodec;
import com.fishscience.repository.FishFileRepository;
import com.fishscience.service.SharedFishService;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

public final class PhotoStorageTest {
    public static void main(String[] args) throws Exception {
        FishPhoto first = photo("F0001", "Larimichthys crocea", "original");
        check(PhotoCodec.decode(PhotoCodec.encode(Optional.of(first))).orElseThrow().sha256().equals(first.sha256()),
                "photo codec round trip");
        check(PhotoCodec.decode(List.of()).isEmpty(), "missing photo");
        byte[] copy = first.content();
        copy[0] = 0;
        check(first.content()[0] != 0, "immutable photo bytes");
        var corrupt = new ArrayList<>(PhotoCodec.encode(Optional.of(first)));
        corrupt.set(10, "bad-checksum");
        try {
            PhotoCodec.decode(corrupt);
            throw new AssertionError("corrupt photo accepted");
        } catch (IOException expected) { }
        try {
            new FishPhoto("F0001", "Larimichthys crocea", "image/jpeg", new byte[]{1, 2, 3},
                    "https://example.org/source", "https://example.org/image", "Test", "CC0",
                    "https://creativecommons.org/publicdomain/zero/1.0/", "invalid");
            throw new AssertionError("invalid image accepted");
        } catch (IllegalArgumentException expected) { }

        if (args.length == 0) {
            System.out.println("PhotoStorageTest: image validation and codec passed.");
            return;
        }
        MySqlDatabase database = MySqlDatabase.fromEnvironment();
        var initial = new RepositoryState(0, FishFileRepository.loadDefault().findAll(), List.of(), List.of());
        MySqlStateRepository.initialize(database, initial, List.of(
                Account.create("viewer", "Viewer", Role.VIEWER, "photo-test-password".toCharArray())));
        var photos = new MySqlPhotoRepository(database);
        photos.putAll(List.of(first));
        photos.putAll(List.of(first));
        check(photos.find("f0001", "Larimichthys crocea").orElseThrow().sha256().equals(first.sha256()),
                "idempotent import and case-insensitive id");
        check(photos.find("F0001", "Wrong species").isEmpty(), "different species cannot reuse a photo");
        try {
            photos.putAll(List.of(photo("F0001", "Larimichthys crocea", "replacement"),
                    photo("F0002", "Pagrus major", "reject-transaction")));
            throw new AssertionError("database CHECK failure was ignored");
        } catch (IOException expected) { }
        check(photos.find("F0001", "Larimichthys crocea").orElseThrow().caption().equals("original"),
                "whole batch rolls back after SQL failure");
        try {
            photos.putAll(List.of(photo("MISSING", "Missing species", "missing")));
            throw new AssertionError("missing fish was accepted");
        } catch (IOException expected) { }

        var backups = Files.createTempDirectory("photo-test-backups-");
        var auth = new AuthService(new MySqlAccountRepository(database), event -> { });
        try (var state = MySqlStateRepository.open(database)) {
            var service = new SharedFishService(state, auth, new FileBackupStore(backups), event -> { }, List::of);
            try (var server = new BackendServer(new InetSocketAddress("127.0.0.1", 0),
                    service, auth, state, ServerOptions.defaults(), photos);
                 var a = new BackendClient(); var b = new BackendClient()) {
                server.start();
                a.connect("127.0.0.1", server.port());
                b.connect("127.0.0.1", server.port());
                try {
                    await(a.photo("F0001"));
                    throw new AssertionError("unauthenticated photo access accepted");
                } catch (ExecutionException expected) {
                    check(expected.getCause() instanceof BackendRemoteException remote
                            && remote.code().equals("UNAUTHENTICATED"), "photo requires login");
                }
                await(a.login("viewer", "photo-test-password".toCharArray()));
                await(b.login("viewer", "photo-test-password".toCharArray()));
                check(await(a.photo("F0001")).orElseThrow().sha256()
                        .equals(await(b.photo("F0001")).orElseThrow().sha256()), "two clients read the same database image");
                check(await(a.photo("F0002")).isEmpty(), "existing fish without a photo");
                state.commit(0, new RepositoryState(0, initial.fishes(), List.of(), List.of()));
                check(await(b.photo("F0001")).isPresent(), "snapshot commit preserves photos");
            }
        } finally {
            Files.deleteIfExists(backups);
        }
        check(new MySqlPhotoRepository(database).find("F0001", "Larimichthys crocea").isPresent(),
                "photo survives repository reopen");
        try (Connection connection = database.connect();
             PreparedStatement corruptPhoto = connection.prepareStatement("UPDATE fish_photo SET sha256='bad' WHERE fish_key='f0001'")) {
            corruptPhoto.executeUpdate();
        }
        try {
            photos.find("F0001", "Larimichthys crocea");
            throw new AssertionError("database corruption was ignored");
        } catch (IOException expected) { }
        System.out.println("PhotoStorageTest: MySQL rollback, persistence, authorization and two-client image retrieval passed.");
    }

    private static FishPhoto photo(String id, String scientificName, String caption) throws IOException {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(4, 3, BufferedImage.TYPE_INT_RGB), "png", bytes);
        return new FishPhoto(id, scientificName, "image/png", bytes.toByteArray(),
                "https://example.org/source", "https://example.org/image", "Test author", "CC0",
                "https://creativecommons.org/publicdomain/zero/1.0/", caption);
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(10, TimeUnit.SECONDS);
    }

    private static void check(boolean condition, String message) {
        if (!condition) { throw new AssertionError(message); }
    }
}