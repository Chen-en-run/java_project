package com.oceanfish.server;

import com.oceanfish.data.FishStore;
import com.oceanfish.data.SampleData;
import com.oceanfish.model.Fish;
import com.oceanfish.net.Protocol;
import com.oceanfish.net.ProtocolException;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 课程演示用的小型协作服务器：共享资料只读、聊天广播、日志落盘。
 * 正式后端可替换本类，客户端协议保持不变。
 */
public final class DemoFishServer {
    public static final int DEFAULT_PORT = 63042;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final int port;
    private final Path dataPath;
    private final Path logPath;
    private final List<Fish> sharedFish;
    private final String sharedCsv;
    private final List<ClientHandler> clients = new CopyOnWriteArrayList<>();
    private final ExecutorService clientPool = Executors.newVirtualThreadPerTaskExecutor();

    private volatile boolean running;
    private ServerSocket serverSocket;

    public DemoFishServer(int port, Path dataPath, Path logPath) throws IOException {
        this.port = port;
        this.dataPath = dataPath.toAbsolutePath().normalize();
        this.logPath = logPath.toAbsolutePath().normalize();
        if (Files.exists(this.dataPath)) {
            this.sharedFish = FishStore.load(this.dataPath);
        } else {
            this.sharedFish = SampleData.fish();
        }
        this.sharedCsv = FishStore.toCsv(sharedFish);
    }

    public void start() throws IOException {
        Files.createDirectories(logPath.getParent());
        serverSocket = new ServerSocket(port);
        running = true;
        log("服务器", "启动", "端口 " + port + "，共享 " + sharedFish.size() + " 条资料");
        System.out.println("海洋鱼类演示服务器已启动");
        System.out.println("  地址: 127.0.0.1  端口: " + port);
        System.out.println("  共享资料: " + sharedFish.size() + " 条");
        System.out.println("  日志: " + logPath);
        System.out.println("  按 Ctrl+C 停止");

        Runtime.getRuntime().addShutdownHook(new Thread(this::stop, "fish-server-shutdown"));

        while (running) {
            try {
                Socket socket = serverSocket.accept();
                ClientHandler handler = new ClientHandler(socket);
                clients.add(handler);
                clientPool.submit(handler);
            } catch (IOException ex) {
                if (running) {
                    System.err.println("接受连接失败：" + ex.getMessage());
                }
            }
        }
    }

    public void stop() {
        if (!running) {
            return;
        }
        running = false;
        try {
            if (serverSocket != null) {
                serverSocket.close();
            }
        } catch (IOException ignored) {
            // 忽略关闭异常
        }
        for (ClientHandler client : clients) {
            client.close();
        }
        clientPool.shutdownNow();
        log("服务器", "停止", "端口 " + port);
    }

    private void broadcast(String line) {
        for (ClientHandler client : clients) {
            client.send(line);
        }
    }

    private synchronized void log(String user, String action, String detail) {
        String line = "[" + LocalDateTime.now().format(TIME) + "] " + user + " | " + action + " | " + detail;
        System.out.println(line);
        try {
            Files.createDirectories(logPath.getParent());
            Files.writeString(logPath, line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            System.err.println("写入服务器日志失败：" + ex.getMessage());
        }
    }

    private final class ClientHandler implements Runnable {
        private final Socket socket;
        private BufferedReader reader;
        private BufferedWriter writer;
        private String nickname = "未命名";
        private String role = "访客";
        private volatile boolean open = true;

        private ClientHandler(Socket socket) {
            this.socket = socket;
        }

        @Override
        public void run() {
            try {
                reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                writer = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
                socket.setSoTimeout(10_000);

                String firstLine = reader.readLine();
                if (firstLine == null) {
                    return;
                }
                List<String> hello = Protocol.decode(firstLine);
                if (!"HELLO".equals(hello.get(0))) {
                    send(Protocol.encode("ERROR", "首条消息必须是 HELLO"));
                    return;
                }
                if (hello.size() >= 2) {
                    nickname = sanitize(hello.get(1), "访客");
                }
                if (hello.size() >= 3) {
                    role = sanitize(hello.get(2), "访客");
                }
                socket.setSoTimeout(0);
                send(Protocol.encode("READY", "海洋鱼类演示服务器 · 只读共享", String.valueOf(sharedFish.size())));
                sendData();
                log(nickname + "(" + role + ")", "连接", socket.getRemoteSocketAddress().toString());
                broadcast(Protocol.encode("NOTICE", nickname + " 加入了协作"));
                broadcast(Protocol.encode("CHAT", "系统",
                        LocalDateTime.now().format(TIME), nickname + " 加入了协作"));

                String line;
                while ((line = reader.readLine()) != null) {
                    List<String> message = Protocol.decode(line);
                    switch (message.get(0)) {
                        case "CHAT" -> {
                            if (message.size() < 2) {
                                continue;
                            }
                            String text = message.get(1);
                            if (text.isBlank()) {
                                continue;
                            }
                            text = text.length() > 500 ? text.substring(0, 500) : text;
                            broadcast(Protocol.encode("CHAT", nickname,
                                    LocalDateTime.now().format(TIME), text));
                            log(nickname + "(" + role + ")", "聊天", text);
                        }
                        case "REFRESH" -> {
                            sendData();
                            log(nickname + "(" + role + ")", "刷新", "下发共享资料");
                        }
                        case "QUIT" -> {
                            return;
                        }
                        case "PING" -> send(Protocol.encode("PONG"));
                        case "ADD", "UPDATE", "DELETE" -> send(Protocol.encode("NOTICE",
                                "演示服务器为只读共享，请在本地资料页编辑后导出；正式后端可替换此限制"));
                        default -> send(Protocol.encode("NOTICE", "未知命令：" + message.get(0)));
                    }
                }
            } catch (ProtocolException ex) {
                log(nickname, "协议错误", ex.getMessage());
                send(Protocol.encode("ERROR", ex.getMessage()));
            } catch (IOException ex) {
                if (open) {
                    log(nickname, "断开", ex.getMessage());
                }
            } finally {
                close();
                clients.remove(this);
                broadcast(Protocol.encode("NOTICE", nickname + " 离开了协作"));
                broadcast(Protocol.encode("CHAT", "系统",
                        LocalDateTime.now().format(TIME), nickname + " 离开了协作"));
            }
        }

        private void sendData() throws IOException {
            String base64 = Base64.getEncoder().encodeToString(sharedCsv.getBytes(StandardCharsets.UTF_8));
            send(Protocol.encode("DATA", String.valueOf(sharedFish.size()), base64));
        }

        private synchronized void send(String line) {
            if (!open || writer == null) {
                return;
            }
            try {
                writer.write(line);
                writer.newLine();
                writer.flush();
            } catch (IOException ex) {
                close();
            }
        }

        private void close() {
            open = false;
            try {
                socket.close();
            } catch (IOException ignored) {
                // 忽略关闭异常
            }
        }
    }

    private static String sanitize(String value, String fallback) {
        String result = value == null ? "" : value.replace('\r', ' ').replace('\n', ' ').trim();
        if (result.isEmpty()) {
            return fallback;
        }
        return result.length() > 30 ? result.substring(0, 30) : result;
    }

    public static void main(String[] args) throws Exception {
        int port = DEFAULT_PORT;
        Path data = Path.of("sample-data", "server-fish.csv");
        for (String arg : args) {
            if (arg.startsWith("--port=")) {
                port = Integer.parseInt(arg.substring("--port=".length()));
            } else if (arg.startsWith("--data=")) {
                data = Path.of(arg.substring("--data=".length()));
            } else if ("--help".equals(arg) || "-h".equals(arg)) {
                System.out.println("用法: java -cp out com.oceanfish.server.DemoFishServer [--port=63042] [--data=sample-data/server-fish.csv]");
                return;
            }
        }
        if (!Files.exists(data)) {
            Files.createDirectories(data.toAbsolutePath().getParent());
            FishStore.save(data, SampleData.fish());
        }
        new DemoFishServer(port, data, Path.of("data", "server.log")).start();
    }
}
