package com.fishscience.server;

import com.fishscience.auth.Account;
import com.fishscience.auth.AuthService;
import com.fishscience.auth.MySqlAccountRepository;
import com.fishscience.auth.Role;
import com.fishscience.client.BackendClient;
import com.fishscience.client.BackendRemoteException;
import com.fishscience.exchange.FileBackupStore;
import com.fishscience.model.Fish;
import com.fishscience.persistence.MySqlDatabase;
import com.fishscience.persistence.MySqlStateRepository;
import com.fishscience.persistence.RepositoryState;
import com.fishscience.protocol.CommentsChangedEvent;
import com.fishscience.protocol.DataChangedEvent;
import com.fishscience.repository.FishFileRepository;
import com.fishscience.service.ChatMessage;
import com.fishscience.service.FishQuery;
import com.fishscience.service.SharedFishService;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

/** Optional integration test. Requires a dedicated, empty schema provisioned with sql/mysql.sql. */
public final class MySqlIntegrationTest {
    private static final String FISH_ID = "MYSQL_TEST";
    private static final BigDecimal LENGTH = new BigDecimal("12.3456789012345678901234567890123456789");

    public static void main(String[] args) throws Exception {
        MySqlDatabase database = MySqlDatabase.fromEnvironment();
        var accounts = List.of(Account.create("admin", "管理员", Role.ADMIN, "mysql-smoke-admin".toCharArray()),
                Account.create("viewer", "访客", Role.VIEWER, "mysql-smoke-viewer".toCharArray()));
        var initial = new RepositoryState(7, FishFileRepository.loadDefault().findAll(), List.of(), List.of());
        try {
            MySqlStateRepository.initialize(database, initial, List.of(accounts.getFirst(), accounts.getFirst()));
            throw new AssertionError("Duplicate username was accepted");
        } catch (IOException ex) {
            check(ex.getCause() instanceof java.sql.SQLException sql && sql.getErrorCode() == 1062,
                    "initialization rolls back a MySQL duplicate username");
        }
        MySqlStateRepository.initialize(database, initial, accounts);
        try {
            MySqlStateRepository.initialize(database, initial, accounts);
            throw new AssertionError("Initialization overwrote populated schema");
        } catch (IOException ex) {
            check(ex.getMessage().contains("already initialized"), "second initialization must be rejected");
        }

        Path backups = Files.createTempDirectory("fishscience-mysql-test-");
        try {
            testTwoClients(database, backups);
        } finally {
            Files.deleteIfExists(backups);
        }

        try (MySqlStateRepository reopened = MySqlStateRepository.open(database)) {
            RepositoryState saved = reopened.snapshot();
            check(saved.revision() == 9, "revision persisted after reopening");
            Fish stored = saved.fishes().stream().filter(fish -> fish.getId().equals(FISH_ID))
                    .findFirst().orElseThrow();
            check(LENGTH.equals(stored.getMaxLengthCm()), "exact decimal persisted");
            check(saved.fishes().stream().anyMatch(fish -> fish.getMaxLengthCm() == null), "unknown length stays null");
            check(saved.comments().size() == 1 && saved.comments().getFirst().text().equals("两行\r\n🐟"),
                    "Unicode comment persisted");
            check(saved.auditEntries().size() == 2, "rejected operations did not change audit");
        }
        System.out.println("MySqlIntegrationTest passed.");
    }

    private static void testTwoClients(MySqlDatabase database, Path backups) throws Exception {
        var accounts = new MySqlAccountRepository(database);
        var auth = new AuthService(accounts, event -> { });
        var dataChanged = new CompletableFuture<Long>();
        var commentsChanged = new CompletableFuture<Long>();
        var chat = new CompletableFuture<String>();
        var listener = new BackendClient.Listener() {
            @Override
            public void onDataChanged(DataChangedEvent event) {
                dataChanged.complete(event.revision());
            }

            @Override
            public void onCommentsChanged(CommentsChangedEvent event) {
                commentsChanged.complete(event.revision());
            }

            @Override
            public void onChat(ChatMessage event) {
                chat.complete(event.id());
            }
        };
        try (MySqlStateRepository repository = MySqlStateRepository.open(database)) {
            try (MySqlStateRepository second = MySqlStateRepository.open(database)) {
                throw new AssertionError("Two servers obtained the same MySQL schema");
            } catch (IOException ex) {
                check(ex.getMessage().contains("already in use"), "exclusive schema reservation");
            }
            var service = new SharedFishService(repository, auth, new FileBackupStore(backups),
                    event -> { }, List::of);
            try (BackendServer server = new BackendServer(new InetSocketAddress("127.0.0.1", 0), service, auth,
                         repository, ServerOptions.defaults());
                 BackendClient admin = new BackendClient();
                 BackendClient viewer = new BackendClient(listener)) {
                server.start();
                admin.connect("127.0.0.1", server.port());
                viewer.connect("127.0.0.1", server.port());
                reject("UNAUTHENTICATED", viewer.list(FishQuery.all()));
                reject("AUTHENTICATION_FAILED", admin.login("admin", "wrong-password".toCharArray()));
                check(await(admin.login("admin", "mysql-smoke-admin".toCharArray())).role() == Role.ADMIN,
                        "MySQL admin login");
                check(await(viewer.login("viewer", "mysql-smoke-viewer".toCharArray())).role() == Role.VIEWER,
                        "MySQL viewer login");
                Fish fish = new Fish(FISH_ID, "鲹鱼", "Test fish", "鲹科", "近海", LENGTH,
                        "https://example.org/fish", "MySQL integration");
                reject("FORBIDDEN", viewer.create(7, fish));
                check(await(admin.create(7, fish)).revision() == 8, "successful MySQL create");
                check(await(dataChanged) == 8, "viewer receives committed revision");
                check(await(viewer.get(FISH_ID)).fish().getNameCn().equals("鲹鱼"), "viewer reads committed fish");
                reject("CONFLICT", admin.update(7, FISH_ID, fish));
                check(await(viewer.addComment(8, FISH_ID, "两行\r\n🐟")).revision() == 9, "MySQL comment committed");
                check(await(commentsChanged) == 9, "viewer receives comment broadcast");
                check(await(admin.get(FISH_ID)).comments().size() == 1, "admin sees viewer comment");
                ChatMessage sent = await(admin.chat("mysql collaboration"));
                check(await(chat).equals(sent.id()), "viewer receives chat");
            }
        }
    }

    private static void reject(String code, CompletableFuture<?> result) throws Exception {
        try {
            await(result);
            throw new AssertionError("Expected remote error " + code);
        } catch (ExecutionException ex) {
            check(ex.getCause() instanceof BackendRemoteException remote && code.equals(remote.code()),
                    "Expected remote error " + code + ", got " + ex.getCause());
        }
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(10, TimeUnit.SECONDS);
    }

    private static void check(boolean passed, String message) {
        if (!passed) {
            throw new AssertionError(message);
        }
    }
}
