package com.oceanfish.net;

import com.oceanfish.data.FishStore;
import com.oceanfish.model.Fish;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

/**
 * 客户端网络层。所有回调都在后台线程触发，Swing 页面负责切回 EDT。
 */
public final class FishClient implements Closeable {
    public interface Listener {
        void onConnected(String message);

        void onDisconnected(String reason);

        void onSnapshot(List<Fish> fish);

        void onChat(String user, String text, String time);

        void onNotice(String text);

        void onError(String message);
    }

    private final Listener listener;
    private final Object writeLock = new Object();

    private Socket socket;
    private BufferedReader reader;
    private BufferedWriter writer;
    private Thread receiver;
    private volatile boolean connected;
    private volatile boolean closing;
    private String nickname;

    public FishClient(Listener listener) {
        this.listener = listener;
    }

    public void connect(String host, int port, String nickname, String roleLabel) throws IOException {
        if (connected) {
            throw new IOException("已经连接到服务器");
        }
        String safeHost = host == null ? "" : host.trim();
        if (safeHost.isEmpty()) {
            throw new IOException("服务器地址不能为空");
        }
        if (port < 1 || port > 65535) {
            throw new IOException("端口必须在 1–65535 之间");
        }
        this.nickname = sanitize(nickname, "访客");
        closing = false;

        Socket candidate = new Socket();
        try {
            candidate.connect(new InetSocketAddress(safeHost, port), 3500);
            candidate.setSoTimeout(4000);
            candidate.setTcpNoDelay(true);
            BufferedReader candidateReader = new BufferedReader(
                    new InputStreamReader(candidate.getInputStream(), StandardCharsets.UTF_8));
            BufferedWriter candidateWriter = new BufferedWriter(
                    new OutputStreamWriter(candidate.getOutputStream(), StandardCharsets.UTF_8));

            writeLine(candidateWriter, Protocol.encode("HELLO", this.nickname, sanitize(roleLabel, "访客")));
            String line = candidateReader.readLine();
            if (line == null) {
                throw new IOException("服务器关闭了连接");
            }
            List<String> ready = Protocol.decode(line);
            if (!"READY".equals(ready.get(0))) {
                throw new IOException("服务器拒绝连接：" + (ready.size() > 1 ? ready.get(1) : line));
            }

            candidate.setSoTimeout(0);
            this.socket = candidate;
            this.reader = candidateReader;
            this.writer = candidateWriter;
            this.connected = true;
            listener.onConnected("已连接 " + safeHost + ":" + port
                    + (ready.size() > 1 ? " · " + ready.get(1) : ""));
            startReceiver();
        } catch (IOException | ProtocolException ex) {
            try {
                candidate.close();
            } catch (IOException ignored) {
                // 关闭失败不掩盖原始错误
            }
            if (ex instanceof IOException io) {
                throw io;
            }
            throw new IOException("握手失败：" + ex.getMessage(), ex);
        }
    }

    private void startReceiver() {
        receiver = new Thread(this::receiveLoop, "fish-client-receiver");
        receiver.setDaemon(true);
        receiver.start();
    }

    private void receiveLoop() {
        String reason = "连接已关闭";
        try {
            String line;
            while ((line = reader.readLine()) != null) {
                List<String> message = Protocol.decode(line);
                String command = message.get(0);
                switch (command) {
                    case "DATA" -> handleData(message);
                    case "CHAT" -> {
                        if (message.size() >= 4) {
                            listener.onChat(message.get(1), message.get(3), message.get(2));
                        }
                    }
                    case "NOTICE" -> {
                        if (message.size() >= 2) {
                            listener.onNotice(message.get(1));
                        }
                    }
                    case "ERROR" -> {
                        if (message.size() >= 2) {
                            listener.onError(message.get(1));
                        }
                    }
                    case "PONG" -> {
                        // 心跳应答，无需处理
                    }
                    default -> listener.onNotice("收到未知消息：" + command);
                }
            }
        } catch (IOException ex) {
            reason = "连接中断：" + ex.getMessage();
        } catch (ProtocolException ex) {
            reason = "服务器消息无法解析：" + ex.getMessage();
        } finally {
            boolean wasConnected = connected;
            connected = false;
            closeQuietly();
            if (wasConnected && !closing) {
                listener.onDisconnected(reason);
            }
        }
    }

    private void handleData(List<String> message) throws ProtocolException {
        if (message.size() < 3) {
            throw new ProtocolException("DATA 消息缺少内容");
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(message.get(2));
            String csv = new String(bytes, StandardCharsets.UTF_8);
            List<Fish> snapshot = FishStore.fromCsv(csv);
            listener.onSnapshot(snapshot);
        } catch (IllegalArgumentException | IOException ex) {
            throw new ProtocolException("共享资料解析失败：" + ex.getMessage(), ex);
        }
    }

    public void requestRefresh() throws IOException {
        send(Protocol.encode("REFRESH"));
    }

    public void sendChat(String text) throws IOException {
        String clean = text == null ? "" : text.trim();
        if (clean.isEmpty()) {
            return;
        }
        if (clean.length() > 500) {
            throw new IOException("聊天内容不能超过 500 个字符");
        }
        send(Protocol.encode("CHAT", clean));
    }

    public void disconnect() {
        boolean wasConnected = connected;
        closing = true;
        connected = false;
        closeQuietly();
        if (wasConnected) {
            listener.onDisconnected("已主动断开连接");
        }
    }

    public boolean isConnected() {
        return connected;
    }

    public String nickname() {
        return nickname;
    }

    private void send(String line) throws IOException {
        synchronized (writeLock) {
            if (!connected || writer == null) {
                throw new IOException("尚未连接服务器");
            }
            writeLine(writer, line);
        }
    }

    private static void writeLine(BufferedWriter writer, String line) throws IOException {
        writer.write(line);
        writer.newLine();
        writer.flush();
    }

    private void closeQuietly() {
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (IOException ignored) {
            // 忽略关闭异常
        }
        socket = null;
        reader = null;
        writer = null;
    }

    @Override
    public void close() {
        disconnect();
    }

    private static String sanitize(String value, String fallback) {
        String result = value == null ? "" : value.replace('\r', ' ').replace('\n', ' ').trim();
        if (result.isEmpty()) {
            return fallback;
        }
        return result.length() > 30 ? result.substring(0, 30) : result;
    }
}
