package com.fishscience.auth;

import com.fishscience.service.ErrorCode;
import com.fishscience.service.ServiceException;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** 服务端连接会话与权限边界；只接受不可信凭据，不接受客户端声明的身份或角色。 */
public final class AuthService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Account DUMMY = dummyAccount();
    private final AccountRepository accounts;
    private final SecurityEventSink events;
    private final Clock clock;
    private final Map<String, Session> sessions = new HashMap<>();

    public AuthService(AccountRepository accounts, SecurityEventSink events) {
        this(accounts, events, Clock.systemUTC());
    }

    public AuthService(AccountRepository accounts, SecurityEventSink events, Clock clock) {
        this.accounts = Objects.requireNonNull(accounts, "accounts");
        this.events = Objects.requireNonNull(events, "events");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public synchronized SessionCredentials login(String connectionId, String username, char[] password)
            throws ServiceException {
        if (!validConnection(connectionId)) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "Invalid server connection identifier");
        }
        // 每次重新认证先撤销旧会话；错误密码或日志失败不得留下旧用户的权限。
        sessions.remove(connectionId);
        Account account;
        try {
            account = username == null ? null : accounts.find(username).orElse(null);
        } catch (IOException ex) {
            throw storageFailure(ex);
        }
        boolean valid = (account == null ? DUMMY : account).verifies(password);
        if (account == null || !valid) {
            event(safeUsername(username), "LOGIN", "REJECTED");
            throw new ServiceException(ErrorCode.AUTHENTICATION_FAILED, "Invalid username or password");
        }
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        AuthenticatedUser user = new AuthenticatedUser(account.username(), account.displayName(), account.role());
        event(user.username(), "LOGIN", "SUCCESS");
        sessions.put(connectionId, new Session(token, user));
        return new SessionCredentials(connectionId, token);
    }

    public synchronized AuthenticatedUser require(SessionCredentials credentials, Permission permission)
            throws ServiceException {
        if (permission == null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "Permission is required");
        }
        Session session = resolve(credentials);
        if (!permission.permits(session.user().role())) {
            event(session.user().username(), "PERMISSION_" + permission.name(), "REJECTED");
            throw new ServiceException(ErrorCode.FORBIDDEN, "Permission denied: " + permission.name());
        }
        return session.user();
    }

    public synchronized void logout(SessionCredentials credentials) throws ServiceException {
        Session session = resolve(credentials);
        sessions.remove(credentials.connectionId());
        event(session.user().username(), "LOGOUT", "SUCCESS");
    }

    public synchronized void disconnect(String connectionId) throws ServiceException {
        Session session = sessions.remove(connectionId);
        if (session != null) {
            event(session.user().username(), "DISCONNECT", "SUCCESS");
        }
    }

    private Session resolve(SessionCredentials credentials) throws ServiceException {
        Session session = credentials == null || !validConnection(credentials.connectionId())
                ? null : sessions.get(credentials.connectionId());
        String token = credentials == null ? null : credentials.token();
        if (session == null || token == null || token.length() != 43
                || !MessageDigest.isEqual(session.token().getBytes(StandardCharsets.UTF_8),
                        token.getBytes(StandardCharsets.UTF_8))) {
            event("<unknown>", "SESSION", "REJECTED");
            throw new ServiceException(ErrorCode.UNAUTHENTICATED, "Authentication required");
        }
        return session;
    }

    private void event(String username, String action, String outcome) throws ServiceException {
        try {
            events.append(new SecurityEvent(Instant.now(clock).toString(), username, action, outcome));
        } catch (IOException ex) {
            throw storageFailure(ex);
        }
    }

    private static ServiceException storageFailure(IOException cause) {
        return new ServiceException(ErrorCode.STORAGE_FAILURE, "Security storage is unavailable", cause);
    }

    private static boolean validConnection(String connectionId) {
        return connectionId != null && !connectionId.isBlank() && connectionId.length() <= 128
                && connectionId.chars().noneMatch(Character::isISOControl);
    }

    private static String safeUsername(String username) {
        if (username == null || username.isBlank()) {
            return "<unknown>";
        }
        StringBuilder safe = new StringBuilder();
        username.codePoints().limit(40).forEach(code -> safe.appendCodePoint(Character.isISOControl(code) || code >= 0xD800 && code <= 0xDFFF ? '_' : code));
        return safe.toString();
    }

    private static Account dummyAccount() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        char[] password = Base64.getEncoder().encodeToString(bytes).toCharArray();
        try {
            return Account.create("dummy", "dummy", Role.VIEWER, password);
        } finally {
            java.util.Arrays.fill(password, '\0');
        }
    }

    private record Session(String token, AuthenticatedUser user) {
        @Override
        public String toString() {
            return "Session[token=<redacted>, user=" + user + "]";
        }
    }
}