package com.fishscience.auth;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** 不保存明文密码；哈希、盐和迭代次数封装于服务端账号对象。 */
public final class Account {
    private static final int ITERATIONS = 600_000;
    private static final int KEY_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final String username;
    private final String displayName;
    private final Role role;
    private final int iterations;
    private final byte[] salt;
    private final byte[] hash;

    private Account(String username, String displayName, Role role, int iterations, byte[] salt, byte[] hash) {
        if (username == null || !username.matches("[A-Za-z0-9_.-]{1,40}")) {
            throw new IllegalArgumentException("Username must contain 1-40 letters, digits, dots, underscores or hyphens");
        }
        if (displayName == null || displayName.isBlank() || displayName.length() > 80
                || displayName.codePoints().anyMatch(code -> Character.isISOControl(code)
                        || code >= 0xD800 && code <= 0xDFFF || code == 0xFFFE || code == 0xFFFF)) {
            throw new IllegalArgumentException("Display name must contain 1-80 printable characters");
        }
        if (iterations < ITERATIONS || iterations > 2_000_000 || salt.length != 16 || hash.length != KEY_BYTES) {
            throw new IllegalArgumentException("Unsupported password hash parameters");
        }
        this.username = username;
        this.displayName = displayName;
        this.role = Objects.requireNonNull(role, "role");
        this.iterations = iterations;
        this.salt = salt.clone();
        this.hash = hash.clone();
    }

    public static Account create(String username, String displayName, Role role, char[] password) {
        if (password == null || password.length < 8 || password.length > 1024
                || allWhitespace(password)) {
            throw new IllegalArgumentException("Password must contain 8-1024 characters and must not be blank");
        }
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        byte[] hash = derive(password, salt, ITERATIONS);
        try {
            return new Account(username, displayName, role, ITERATIONS, salt, hash);
        } finally {
            Arrays.fill(hash, (byte) 0);
        }
    }

    static Account stored(String username, String displayName, Role role, int iterations,
                          String encodedSalt, String encodedHash) {
        return new Account(username, displayName, role, iterations,
                Base64.getDecoder().decode(encodedSalt), Base64.getDecoder().decode(encodedHash));
    }

    public String username() { return username; }
    public String displayName() { return displayName; }
    public Role role() { return role; }
    int iterations() { return iterations; }
    String encodedSalt() { return Base64.getEncoder().encodeToString(salt); }
    String encodedHash() { return Base64.getEncoder().encodeToString(hash); }

    boolean verifies(char[] password) {
        if (password == null || password.length > 1024) {
            return false;
        }
        byte[] actual = derive(password, salt, iterations);
        try {
            return MessageDigest.isEqual(hash, actual);
        } finally {
            Arrays.fill(actual, (byte) 0);
        }
    }

    private static byte[] derive(char[] password, byte[] salt, int iterations) {
        PBEKeySpec specification = new PBEKeySpec(password, salt, iterations, KEY_BYTES * 8);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(specification).getEncoded();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("JDK password hashing is unavailable", ex);
        } finally {
            specification.clearPassword();
        }
    }

    private static boolean allWhitespace(char[] password) {
        for (char value : password) {
            if (!Character.isWhitespace(value)) {
                return false;
            }
        }
        return true;
    }
}