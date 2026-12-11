package com.fishscience.auth;

import com.fishscience.service.ErrorCode;
import com.fishscience.service.ServiceException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** 无窗口、无网络的认证边界验收；所有账号均由测试显式初始化。 */
public final class AuthServiceTest {
    private static final char[] PASSWORD = "test-pass-2026".toCharArray();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-11T08:00:00Z"), ZoneOffset.UTC);

    private AuthServiceTest() {
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("fishscience-auth-");
        try {
            List<Account> accounts = List.of(
                    Account.create("admin", "管理员", Role.ADMIN, PASSWORD),
                    Account.create("editor", "编辑员", Role.EDITOR, PASSWORD),
                    Account.create("viewer", "访客", Role.VIEWER, PASSWORD));
            FileAccountRepository repository = FileAccountRepository.bootstrap(root.resolve("accounts.properties"), accounts);
            testAccountPersistence(root, repository, accounts);
            testCorruptConfiguration(root, accounts);
            testPermissionMatrix(repository);
            testCredentialsAndLifecycle(repository);
            testFailedReloginRevokesOldSession(repository);
            testAuditFailuresAreClosed(repository);
            testSecurityLogs(root, repository);
            testMalformedInputs(repository);
            System.out.println("AuthServiceTest: 8 groups passed.");
        } finally {
            deleteTree(root);
        }
    }

    private static void testAccountPersistence(Path root, FileAccountRepository repository,
                                               List<Account> accounts) throws Exception {
        Path file = root.resolve("accounts.properties");
        String text = Files.readString(file, StandardCharsets.UTF_8);
        check(!text.contains(new String(PASSWORD)), "account file must not contain plaintext passwords");
        check(!accounts.get(0).encodedSalt().equals(accounts.get(1).encodedSalt()), "same password needs distinct salts");
        check(!accounts.get(0).encodedHash().equals(accounts.get(1).encodedHash()), "salt must affect password hash");
        FileAccountRepository reopened = FileAccountRepository.open(file);
        check(reopened.find("admin").orElseThrow().verifies(PASSWORD), "password survives reopen");
        check(!reopened.find("admin").orElseThrow().verifies("wrong-pass".toCharArray()), "wrong password rejected");
        check(reopened.find("editor").orElseThrow().role() == Role.EDITOR, "server role persists");
        check(reopened.find("viewer").orElseThrow().displayName().equals("访客"), "UTF-8 display name persists");
        check(repository.find("ADMIN").isEmpty(), "usernames are case sensitive");
        byte[] previous = Files.readAllBytes(file);
        expectIo(() -> FileAccountRepository.bootstrap(file, accounts));
        check(Arrays.equals(previous, Files.readAllBytes(file)), "bootstrap must not overwrite an existing file");
        expectInvalid(() -> FileAccountRepository.bootstrap(root.resolve("empty.properties"), List.of()));
        expectInvalid(() -> FileAccountRepository.bootstrap(root.resolve("duplicate.properties"),
                List.of(accounts.get(0), accounts.get(0))));
        expectInvalid(() -> Account.create("bad user", "name", Role.VIEWER, PASSWORD));
        expectInvalid(() -> Account.create("user", "name", Role.VIEWER, "short".toCharArray()));
        for (String invalidName : List.of("name\uD800", "name\uDC00", "name\uFFFE", "name\uFFFF")) {
            expectInvalid(() -> Account.create("user", invalidName, Role.VIEWER, PASSWORD));
        }
        check(Account.create("emoji", "用户🐟", Role.VIEWER, PASSWORD).displayName().equals("用户🐟"),
                "valid supplementary Unicode remains supported");
    }

    private static void testCorruptConfiguration(Path root, List<Account> accounts) throws Exception {
        Path missing = root.resolve("missing.properties");
        expectIo(() -> FileAccountRepository.open(missing));
        check(!Files.exists(missing), "missing configuration must not create default accounts");
        String valid = Files.readString(root.resolve("accounts.properties"));
        List<String> corrupt = List.of("broken", valid + "\nformatVersion=1\n", valid + "\nextra=yes\n",
                valid.replace("account.admin.role=ADMIN", "account.admin.role=ROOT"),
                valid.replace("account.admin.iterations=600000", "account.admin.iterations=1"),
                valid.replace("formatVersion=1", "formatVersion=2"),
                valid.replace(accounts.get(0).encodedHash().replace("=", "\\="), "broken"));
        Path file = root.resolve("corrupt.properties");
        for (String broken : corrupt) {
            check(!broken.equals(valid), "corrupt fixture must alter configuration");
            Files.writeString(file, broken, StandardCharsets.UTF_8);
            expectIo(() -> FileAccountRepository.open(file));
            expectIo(() -> FileAccountRepository.bootstrap(file, accounts));
            check(Files.readString(file).equals(broken), "corrupt configuration must remain unchanged");
        }
    }

    private static void testPermissionMatrix(AccountRepository repository) throws Exception {
        List<SecurityEvent> events = new ArrayList<>();
        AuthService auth = new AuthService(repository, events::add, CLOCK);
        for (Role role : Role.values()) {
            String username = role.name().toLowerCase(java.util.Locale.ROOT);
            SessionCredentials credentials = auth.login("connection-" + username, username, PASSWORD);
            for (Permission permission : Permission.values()) {
                boolean permitted = switch (permission) {
                    case READ, COMMENT, CHAT -> true;
                    case EDIT, IMPORT, BACKUP -> role != Role.VIEWER;
                    case RESTORE, VIEW_LOGS -> role == Role.ADMIN;
                };
                if (permitted) {
                    AuthenticatedUser user = auth.require(credentials, permission);
                    check(user.username().equals(username) && user.role() == role, "role comes from server account");
                } else {
                    expectCode(ErrorCode.FORBIDDEN, () -> auth.require(credentials, permission));
                }
            }
        }
        check(events.stream().anyMatch(event -> event.action().equals("PERMISSION_EDIT")
                && event.username().equals("viewer") && event.outcome().equals("REJECTED")), "permission denials audited");
    }

    private static void testCredentialsAndLifecycle(AccountRepository repository) throws Exception {
        AuthService auth = new AuthService(repository, event -> { }, CLOCK);
        SessionCredentials admin = auth.login("connection-admin", "admin", PASSWORD);
        check(admin.token().length() == 43, "token contains 256 random bits");
        check(!admin.toString().contains(admin.token()), "handle toString redacts token");
        expectCode(ErrorCode.UNAUTHENTICATED,
                () -> auth.require(new SessionCredentials("other-connection", admin.token()), Permission.READ));
        expectCode(ErrorCode.UNAUTHENTICATED,
                () -> auth.require(new SessionCredentials(admin.connectionId(), "x".repeat(43)), Permission.READ));
        auth.require(admin, Permission.RESTORE);
        SessionCredentials viewer = auth.login(admin.connectionId(), "viewer", PASSWORD);
        check(!viewer.token().equals(admin.token()), "successful relogin rotates token");
        expectCode(ErrorCode.UNAUTHENTICATED, () -> auth.require(admin, Permission.READ));
        expectCode(ErrorCode.FORBIDDEN, () -> auth.require(viewer, Permission.RESTORE));
        auth.logout(viewer);
        expectCode(ErrorCode.UNAUTHENTICATED, () -> auth.require(viewer, Permission.READ));
        SessionCredentials editor = auth.login("connection-editor", "editor", PASSWORD);
        auth.disconnect(editor.connectionId());
        expectCode(ErrorCode.UNAUTHENTICATED, () -> auth.require(editor, Permission.READ));
        auth.disconnect(editor.connectionId());
    }

    private static void testFailedReloginRevokesOldSession(AccountRepository repository) throws Exception {
        List<SecurityEvent> events = new ArrayList<>();
        AuthService auth = new AuthService(repository, events::add, CLOCK);
        SessionCredentials old = auth.login("same-connection", "admin", PASSWORD);
        String existing = messageOf(ErrorCode.AUTHENTICATION_FAILED,
                () -> auth.login("same-connection", "admin", "wrong-pass".toCharArray()));
        expectCode(ErrorCode.UNAUTHENTICATED, () -> auth.require(old, Permission.RESTORE));
        String absent = messageOf(ErrorCode.AUTHENTICATION_FAILED,
                () -> auth.login("same-connection", "absent", "wrong-pass".toCharArray()));
        check(existing.equals(absent), "unknown account and wrong password must use the same public error");
        check(events.stream().filter(event -> event.action().equals("LOGIN")
                && event.outcome().equals("REJECTED")).count() == 2, "failed logins audited");
    }

    private static void testAuditFailuresAreClosed(AccountRepository repository) throws Exception {
        AtomicBoolean fail = new AtomicBoolean();
        SecurityEventSink sink = event -> {
            if (fail.get()) {
                throw new IOException("simulated log failure");
            }
        };
        AuthService auth = new AuthService(repository, sink, CLOCK);
        SessionCredentials old = auth.login("io-connection", "admin", PASSWORD);
        fail.set(true);
        expectCode(ErrorCode.STORAGE_FAILURE, () -> auth.login("io-connection", "viewer", PASSWORD));
        fail.set(false);
        expectCode(ErrorCode.UNAUTHENTICATED, () -> auth.require(old, Permission.READ));
        SessionCredentials logout = auth.login("io-connection", "admin", PASSWORD);
        fail.set(true);
        expectCode(ErrorCode.STORAGE_FAILURE, () -> auth.logout(logout));
        fail.set(false);
        expectCode(ErrorCode.UNAUTHENTICATED, () -> auth.require(logout, Permission.READ));
        AuthService brokenAccounts = new AuthService(username -> { throw new IOException("account IO"); }, sink, CLOCK);
        expectCode(ErrorCode.STORAGE_FAILURE, () -> brokenAccounts.login("connection", "admin", PASSWORD));
        AuthService brokenLog = new AuthService(repository, event -> { throw new IOException("log IO"); }, CLOCK);
        expectCode(ErrorCode.STORAGE_FAILURE, () -> brokenLog.login("connection", "admin", PASSWORD));
    }

    private static void testSecurityLogs(Path root, AccountRepository repository) throws Exception {
        Path path = root.resolve("security.log");
        FileSecurityEventLog log = new FileSecurityEventLog(path);
        check(log.read().isEmpty(), "missing security log reads empty");
        AuthService auth = new AuthService(repository, log, CLOCK);
        SessionCredentials credentials = auth.login("private-connection", "viewer", PASSWORD);
        expectCode(ErrorCode.FORBIDDEN, () -> auth.require(credentials, Permission.EDIT));
        auth.logout(credentials);
        expectCode(ErrorCode.AUTHENTICATION_FAILED,
                () -> auth.login("private-connection", "forged\nLOGIN\tuser", "wrong-pass".toCharArray()));
        List<SecurityEvent> events = new FileSecurityEventLog(path).read();
        check(events.size() == 4, "security events survive reopen without injected extra records");
        check(events.get(0).time().equals("2026-12-11T08:00:00Z"), "timestamps generated by server clock");
        check(events.get(3).username().equals("forged_LOGIN_user"), "untrusted username control characters sanitized");
        String records = events.toString();
        check(!records.contains(credentials.token()) && !records.contains(new String(PASSWORD))
                && !records.contains("wrong-pass") && !records.contains("private-connection"), "no secrets or connection IDs logged");
        try {
            events.clear();
            throw new AssertionError("security log view must be immutable");
        } catch (UnsupportedOperationException expected) {
            // Read-only snapshots cannot bypass the logger.
        }
        byte[] previous = Files.readAllBytes(path);
        Path occupied = Files.createDirectory(root.resolve("blocked.log"));
        Files.writeString(occupied.resolve("keep"), "keep");
        FileSecurityEventLog blocked = new FileSecurityEventLog(occupied);
        expectIo(() -> blocked.append(new SecurityEvent("time", "user", "LOGIN", "SUCCESS")));
        check(Files.readString(occupied.resolve("keep")).equals("keep"), "failed logging preserves target");
        check(Arrays.equals(previous, Files.readAllBytes(path)), "unrelated log unaffected by failure");
        String encoded = java.util.Base64.getEncoder().encodeToString("value".getBytes(StandardCharsets.UTF_8));
        Files.writeString(path, "FISHSCIENCE-SECURITY/1\n/w==\t" + encoded + "\t" + encoded + "\t" + encoded + "\n");
        expectIo(log::read);
        Files.writeString(path, "broken");
        expectIo(log::read);
        expectIo(() -> log.append(new SecurityEvent("time", "user", "LOGIN", "SUCCESS")));
        check(Files.readString(path).equals("broken"), "corrupt log must not be overwritten");
    }

    private static void testMalformedInputs(AccountRepository repository) throws Exception {
        AuthService auth = new AuthService(repository, event -> { }, CLOCK);
        expectCode(ErrorCode.INVALID_ARGUMENT, () -> auth.login("", "admin", PASSWORD));
        expectCode(ErrorCode.INVALID_ARGUMENT, () -> auth.login("line\nconnection", "admin", PASSWORD));
        expectCode(ErrorCode.AUTHENTICATION_FAILED, () -> auth.login("connection", null, PASSWORD));
        expectCode(ErrorCode.AUTHENTICATION_FAILED, () -> auth.login("connection", "admin", null));
        expectCode(ErrorCode.UNAUTHENTICATED, () -> auth.require(null, Permission.READ));
        expectCode(ErrorCode.UNAUTHENTICATED,
                () -> auth.require(new SessionCredentials(null, null), Permission.READ));
        expectCode(ErrorCode.UNAUTHENTICATED,
                () -> auth.require(new SessionCredentials("connection", "x".repeat(100_000)), Permission.READ));
    }

    private static void expectCode(ErrorCode code, Checked action) throws Exception {
        messageOf(code, action);
    }

    private static String messageOf(ErrorCode code, Checked action) throws Exception {
        try {
            action.run();
        } catch (ServiceException ex) {
            check(ex.code() == code, "expected " + code + ", got " + ex.code());
            return ex.getMessage();
        }
        throw new AssertionError("expected " + code);
    }

    private static void expectIo(Checked action) throws Exception {
        try {
            action.run();
        } catch (IOException expected) {
            return;
        }
        throw new AssertionError("expected IOException");
    }

    private static void expectInvalid(Checked action) throws Exception {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("expected IllegalArgumentException");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void deleteTree(Path root) throws IOException {
        Path absolute = root.toAbsolutePath().normalize();
        if (!absolute.getParent().equals(Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize())
                || !absolute.getFileName().toString().startsWith("fishscience-auth-")) {
            throw new IOException("Refusing unexpected cleanup target: " + absolute);
        }
        try (var paths = Files.walk(absolute)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    @FunctionalInterface
    private interface Checked {
        void run() throws Exception;
    }
}