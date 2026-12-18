package com.fishscience.auth;

import java.io.IOException;
import java.io.Reader;
import java.io.StringWriter;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;

/** 服务端账号配置的文件实现；只显式初始化，不提供默认账号或覆盖已有配置。 */
public final class FileAccountRepository implements AccountRepository {
    private final Map<String, Account> accounts;

    private FileAccountRepository(Map<String, Account> accounts) {
        this.accounts = Map.copyOf(accounts);
    }

    public static FileAccountRepository bootstrap(Path path, List<Account> initialAccounts) throws IOException {
        Objects.requireNonNull(initialAccounts, "initialAccounts");
        if (initialAccounts.isEmpty()) {
            throw new IllegalArgumentException("At least one initial account is required");
        }
        Map<String, Account> accounts = new LinkedHashMap<>();
        for (Account account : initialAccounts) {
            Objects.requireNonNull(account, "account");
            if (accounts.putIfAbsent(account.username(), account) != null) {
                throw new IllegalArgumentException("Duplicate initial username");
            }
        }
        Path absolute = path.toAbsolutePath().normalize();
        Files.createDirectories(absolute.getParent());
        Properties properties = new Properties();
        properties.setProperty("formatVersion", "1");
        properties.setProperty("usernames", String.join(",", accounts.keySet()));
        for (Account account : accounts.values()) {
            String prefix = "account." + account.username() + ".";
            properties.setProperty(prefix + "displayName", account.displayName());
            properties.setProperty(prefix + "role", account.role().name());
            properties.setProperty(prefix + "iterations", Integer.toString(account.iterations()));
            properties.setProperty(prefix + "salt", account.encodedSalt());
            properties.setProperty(prefix + "hash", account.encodedHash());
        }
        StringWriter text = new StringWriter();
        properties.store(text, "FishScience accounts; PBKDF2WithHmacSHA256; no plaintext passwords");
        // 完整写入临时文件后以硬链接原子发布：CREATE_NEW 语义，绝不覆盖既有配置。
        // 这是首次初始化，不支持原子硬链接的文件系统明确报错，不回退到部分可见写入。
        Path temporary = Files.createTempFile(absolute.getParent(), ".accounts-", ".tmp");
        try {
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                ByteBuffer bytes = StandardCharsets.UTF_8.encode(text.toString());
                while (bytes.hasRemaining()) {
                    channel.write(bytes);
                }
                channel.force(true);
            }
            try {
                Files.createLink(absolute, temporary);
            } catch (UnsupportedOperationException ex) {
                throw new IOException("Account initialization requires atomic hard-link creation", ex);
            }
        } catch (IOException | RuntimeException ex) {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException cleanup) {
                ex.addSuppressed(cleanup);
            }
            throw ex;
        }
        // 发布已成功；临时别名清理失败不能把成功初始化误报为失败。
        try {
            Files.deleteIfExists(temporary);
        } catch (IOException ignored) {
            temporary.toFile().deleteOnExit();
        }
        return new FileAccountRepository(accounts);
    }

    public static FileAccountRepository open(Path path) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Account configuration must be an existing regular file: " + path);
        }
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            Properties properties = new Properties() {
                @Override
                public synchronized Object put(Object key, Object value) {
                    if (containsKey(key)) {
                        throw new IllegalArgumentException("Duplicate account configuration property");
                    }
                    return super.put(key, value);
                }
            };
            properties.load(reader);
            if (!"1".equals(properties.getProperty("formatVersion"))) {
                throw new IllegalArgumentException("Unsupported account format");
            }
            String usernames = Objects.requireNonNull(properties.getProperty("usernames"), "usernames");
            Map<String, Account> accounts = new LinkedHashMap<>();
            Set<String> expected = new HashSet<>(List.of("formatVersion", "usernames"));
            for (String username : usernames.split(",", -1)) {
                String prefix = "account." + username + ".";
                for (String suffix : List.of("displayName", "role", "iterations", "salt", "hash")) {
                    expected.add(prefix + suffix);
                }
                Account account = Account.stored(username,
                        Objects.requireNonNull(properties.getProperty(prefix + "displayName")),
                        Role.valueOf(Objects.requireNonNull(properties.getProperty(prefix + "role"))),
                        Integer.parseInt(properties.getProperty(prefix + "iterations")),
                        Objects.requireNonNull(properties.getProperty(prefix + "salt")),
                        Objects.requireNonNull(properties.getProperty(prefix + "hash")));
                if (accounts.putIfAbsent(username, account) != null) {
                    throw new IllegalArgumentException("Duplicate configured username");
                }
            }
            if (!properties.stringPropertyNames().equals(expected)) {
                throw new IllegalArgumentException("Unexpected account configuration properties");
            }
            return new FileAccountRepository(accounts);
        } catch (RuntimeException ex) {
            throw new IOException("Invalid account configuration: " + path, ex);
        }
    }

    public List<Account> accounts() {
        return List.copyOf(accounts.values());
    }

    @Override
    public Optional<Account> find(String username) {
        return Optional.ofNullable(accounts.get(username));
    }
}