package com.fishscience.server;

import com.fishscience.auth.Account;
import com.fishscience.auth.AccountRepository;
import com.fishscience.auth.AuthService;
import com.fishscience.auth.FileAccountRepository;
import com.fishscience.auth.FileSecurityEventLog;
import com.fishscience.auth.MySqlAccountRepository;
import com.fishscience.auth.Role;
import com.fishscience.exchange.FileBackupStore;
import com.fishscience.persistence.FileStateRepository;
import com.fishscience.persistence.MySqlDatabase;
import com.fishscience.persistence.MySqlPhotoRepository;
import com.fishscience.persistence.MySqlStateRepository;
import com.fishscience.persistence.RepositoryState;
import com.fishscience.persistence.StateRepository;
import com.fishscience.repository.FishFileRepository;
import com.fishscience.service.SharedFishService;

import java.io.Console;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/** 正式服务的存储组装入口。 */
public final class BackendServerMain {
    private BackendServerMain() { }

    public static void main(String[] args) {
        try {
            Options options = Options.parse(args);
            if (options.help()) {
                System.out.println("Usage: BackendServerMain [--host=127.0.0.1] [--port=63043] [--data=data/server]");
                System.out.println("    [--mysql] [--init-accounts | --migrate-files] [--help]");
                System.out.println("--init-accounts prompts for three passwords. --mysql reads FISHSCIENCE_MYSQL_* settings.");
                System.out.println("--mysql --migrate-files copies existing file accounts and state into an empty schema.");
                return;
            }
            MySqlDatabase database = options.mysql() ? MySqlDatabase.fromEnvironment() : null;
            if (options.initialize()) {
                initialize(options.directory(), database);
            } else if (options.migrate()) {
                migrate(options.directory(), database);
            } else {
                serve(options, database);
            }
        } catch (IOException | IllegalArgumentException ex) {
            System.err.println("Backend could not start or stop: " + ex.getMessage());
            System.exit(1);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            System.err.println("Backend interrupted");
            System.exit(1);
        }
    }

    private static void initialize(Path directory, MySqlDatabase database) throws IOException {
        Console console = System.console();
        if (console == null) {
            throw new IOException("Account initialization needs an interactive console; run backend.bat --init-accounts in a terminal");
        }
        List<Account> accounts = new ArrayList<>();
        for (Role role : List.of(Role.ADMIN, Role.EDITOR, Role.VIEWER)) {
            String username = role.name().toLowerCase(java.util.Locale.ROOT);
            String displayName = switch (role) {
                case ADMIN -> "管理员";
                case EDITOR -> "编辑员";
                case VIEWER -> "访客";
            };
            char[] password = console.readPassword("Password for %s: ", username);
            char[] confirmation = console.readPassword("Confirm password for %s: ", username);
            try {
                if (password == null || confirmation == null || !Arrays.equals(password, confirmation)) {
                    throw new IOException("Password confirmation did not match");
                }
                accounts.add(Account.create(username, displayName, role, password));
            } finally {
                if (password != null) { Arrays.fill(password, '\0'); }
                if (confirmation != null) { Arrays.fill(confirmation, '\0'); }
            }
        }
        if (database == null) {
            FileAccountRepository.bootstrap(directory.resolve("accounts.properties"), accounts);
        } else {
            RepositoryState initial = new RepositoryState(0, FishFileRepository.loadDefault().findAll(),
                    List.of(), List.of());
            MySqlStateRepository.initialize(database, initial, accounts);
        }
        System.out.println("Created server accounts admin/editor/viewer. Start backend.bat to serve.");
    }

    private static void migrate(Path directory, MySqlDatabase database) throws IOException {
        FileAccountRepository accounts = FileAccountRepository.open(directory.resolve("accounts.properties"));
        if (!Files.isRegularFile(directory.resolve("state.xml"), LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Migration requires an existing state.xml in " + directory);
        }
        try (StateRepository source = FileStateRepository.open(directory, () -> {
            throw new IOException("Migration source state.xml disappeared");
        })) {
            RepositoryState state = source.snapshot();
            MySqlStateRepository.initialize(database, state, accounts.accounts());
            System.out.println("Migrated MySQL state at revision " + state.revision()
                    + " with " + state.fishes().size() + " fish and " + state.comments().size() + " comments.");
        }
    }

    private static void serve(Options options, MySqlDatabase database) throws IOException, InterruptedException {
        AccountRepository accounts = database == null
                ? FileAccountRepository.open(options.directory().resolve("accounts.properties"))
                : new MySqlAccountRepository(database);
        FileSecurityEventLog security = new FileSecurityEventLog(options.directory().resolve("security.log"));
        AuthService auth = new AuthService(accounts, security);
        StateRepository repository = database == null
                ? FileStateRepository.open(options.directory())
                : MySqlStateRepository.open(database);
        BackendServer server;
        try {
            SharedFishService service = new SharedFishService(repository, auth,
                    new FileBackupStore(options.directory().resolve("backups")), security, security::read);
            server = new BackendServer(new InetSocketAddress(options.host(), options.port()),
                    service, auth, repository, ServerOptions.defaults(),
                    database == null ? (id, scientificName) -> java.util.Optional.empty()
                            : new MySqlPhotoRepository(database));
        } catch (IOException | RuntimeException ex) {
            try { repository.close(); } catch (IOException cleanup) { ex.addSuppressed(cleanup); }
            throw ex;
        }
        Stopper stopper = new Stopper(server, repository);
        Thread hook = new Thread(stopper::stop, "backend-shutdown");
        try {
            Runtime.getRuntime().addShutdownHook(hook);
            server.start();
            System.out.println("BACKEND_READY " + options.host() + ":" + server.port());
            System.out.flush();
            stopper.await();
        } finally {
            stopper.stop();
            try { Runtime.getRuntime().removeShutdownHook(hook); } catch (IllegalStateException ignored) {
                // The JVM is already running shutdown hooks.
            }
        }
        if (stopper.failure() != null) {
            throw stopper.failure();
        }
    }

    /** 有界关闭失败时保留仓库锁到进程退出，不能释放仍被在途请求使用的仓库。 */
    private static final class Stopper {
        private final BackendServer server;
        private final StateRepository repository;
        private final CountDownLatch stopped = new CountDownLatch(1);
        private boolean called;
        private IOException failure;

        Stopper(BackendServer server, StateRepository repository) {
            this.server = server;
            this.repository = repository;
        }

        synchronized void stop() {
            if (called) { return; }
            called = true;
            try {
                server.close();
                repository.close();
            } catch (IOException ex) {
                failure = ex;
                System.err.println("Backend shutdown failed; repository is not released before active requests stop");
            } finally {
                stopped.countDown();
            }
        }

        void await() throws InterruptedException { stopped.await(); }
        synchronized IOException failure() { return failure; }
    }

    private record Options(String host, int port, Path directory, boolean initialize, boolean mysql,
                           boolean migrate, boolean help) {
        static Options parse(String[] args) {
            String host = "127.0.0.1";
            int port = 63043;
            Path directory = Path.of("data", "server");
            boolean initialize = false;
            boolean mysql = false;
            boolean migrate = false;
            boolean help = false;
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (String argument : args) {
                String key = argument.contains("=") ? argument.substring(0, argument.indexOf('=')) : argument;
                if (!seen.add(key)) { throw new IllegalArgumentException("Duplicate option; see --help"); }
                if (argument.startsWith("--host=")) { host = argument.substring(7); }
                else if (argument.startsWith("--port=")) {
                    try { port = Integer.parseInt(argument.substring(7)); }
                    catch (NumberFormatException ex) { throw new IllegalArgumentException("Invalid port"); }
                } else if (argument.startsWith("--data=")) {
                    if (argument.substring(7).isBlank()) { throw new IllegalArgumentException("Data directory is required"); }
                    directory = Path.of(argument.substring(7));
                } else if (argument.equals("--init-accounts")) { initialize = true; }
                else if (argument.equals("--mysql")) { mysql = true; }
                else if (argument.equals("--migrate-files")) { migrate = true; }
                else if (argument.equals("--help")) { help = true; }
                else { throw new IllegalArgumentException("Unknown option; see --help"); }
            }
            if (port < 0 || port > 65535 || host.isBlank() || host.length() > 253
                    || !host.matches("[A-Za-z0-9_.:%\\[\\]-]+")) {
                throw new IllegalArgumentException("Invalid bind address or port");
            }
            if (migrate && (!mysql || initialize)) {
                throw new IllegalArgumentException("--migrate-files requires --mysql and cannot be combined with --init-accounts");
            }
            return new Options(host, port, directory.toAbsolutePath().normalize(), initialize, mysql, migrate, help);
        }
    }
}