package com.oceanfish.ui;

import com.fishscience.client.BackendRemoteException;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/**
 * 将正式后端的错误码和网络异常转换成用户可读的中文提示。
 */
final class BackendErrors {
    private BackendErrors() {
    }

    static boolean isSessionExpired(Throwable error) {
        Throwable cause = rootCause(error);
        return cause instanceof BackendRemoteException remote
                && ("UNAUTHENTICATED".equals(remote.code()) || "AUTHENTICATION_FAILED".equals(remote.code()));
    }

    static boolean isConflict(Throwable error) {
        Throwable cause = rootCause(error);
        return cause instanceof BackendRemoteException remote && "CONFLICT".equals(remote.code());
    }

    static boolean isForbidden(Throwable error) {
        Throwable cause = rootCause(error);
        return cause instanceof BackendRemoteException remote && "FORBIDDEN".equals(remote.code());
    }

    static String message(Throwable error) {
        Throwable cause = rootCause(error);
        if (cause instanceof BackendRemoteException remote) {
            return switch (remote.code()) {
                case "UNAUTHENTICATED" -> "登录状态已失效，请重新连接。";
                case "AUTHENTICATION_FAILED" -> "账号或密码不正确。";
                case "FORBIDDEN" -> "当前服务器账号没有执行该操作的权限。";
                case "CONFLICT" -> "资料已被其他成员修改，请刷新后重试。";
                case "NOT_FOUND" -> "资料不存在，可能已被其他成员删除。";
                case "DUPLICATE_ID" -> "资料编号已存在。";
                case "INVALID_ARGUMENT" -> messageOrDefault(remote.getMessage(), "提交的内容不符合服务器校验要求。");
                case "STORAGE_FAILURE" -> "服务器保存失败，请稍后重试。";
                default -> messageOrDefault(remote.getMessage(), "服务器拒绝了该操作。");
            };
        }
        if (cause instanceof ConnectException) {
            return "无法连接服务器，请确认后台服务已启动、地址和端口正确。";
        }
        if (cause instanceof SocketTimeoutException) {
            return "连接或请求超时，请确认服务器状态后重试。";
        }
        String message = cause.getMessage() == null ? "" : cause.getMessage();
        if (message.contains("Connection refused")) {
            return "无法连接服务器，请确认后台服务已启动、地址和端口正确。";
        }
        if (message.contains("timed out")) {
            return "连接或请求超时，请确认服务器状态后重试。";
        }
        if (message.contains("Client is not connected")) {
            return "服务器连接已断开，请重新连接。";
        }
        return message.isBlank() ? "操作失败，请稍后重试。" : message;
    }

    private static Throwable rootCause(Throwable error) {
        Throwable cause = error;
        while ((cause instanceof CompletionException || cause instanceof ExecutionException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    private static String messageOrDefault(String message, String fallback) {
        return message == null || message.isBlank() ? fallback : message;
    }
}
