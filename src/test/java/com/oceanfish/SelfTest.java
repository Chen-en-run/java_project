package com.oceanfish;

import com.oceanfish.data.FishStore;
import com.oceanfish.data.SampleData;
import com.oceanfish.model.AuditEntry;
import com.oceanfish.model.Fish;
import com.oceanfish.model.Role;
import com.oceanfish.model.Stats;
import com.oceanfish.model.User;
import com.oceanfish.net.FishClient;
import com.oceanfish.net.Protocol;
import com.oceanfish.net.ProtocolException;
import com.oceanfish.server.DemoFishServer;
import com.oceanfish.service.FishQueries;
import com.oceanfish.service.FishService;
import com.oceanfish.service.FishValidator;
import com.oceanfish.service.ValidationException;
import com.oceanfish.ui.FishTableModel;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 无界面自检：不启动窗口，覆盖 CSV、校验、查询、服务、导出/备份、协议和协作连接。
 * 运行：java -cp out com.oceanfish.SelfTest
 */
public final class SelfTest {
    private static int passed;
    private static int failed;

    private SelfTest() {
    }

    public static void main(String[] args) {
        System.out.println("== 海洋鱼类信息管理系统 · 自检 ==");
        test("role_permissions", SelfTest::rolePermissions);
        test("csv_roundtrip", SelfTest::csvRoundtrip);
        test("csv_rejects_duplicate", SelfTest::csvRejectsDuplicate);
        test("validator", SelfTest::validator);
        test("queries_filter_sort", SelfTest::queriesFilterSort);
        test("stats", SelfTest::stats);
        test("table_model", SelfTest::tableModel);
        test("service_crud_export_backup", SelfTest::serviceCrudExportBackup);
        test("protocol", SelfTest::protocol);
        test("collaboration_roundtrip", SelfTest::collaborationRoundtrip);
        System.out.println();
        System.out.println("结果：" + passed + " 通过，" + failed + " 失败");
        System.exit(failed == 0 ? 0 : 1);
    }

    private static void rolePermissions() {
        check(Role.ADMIN.canEditData() && Role.ADMIN.canDeleteData()
                && Role.ADMIN.canBackup() && Role.ADMIN.canRestore() && Role.ADMIN.canViewLogs(),
                "管理员应拥有全部权限");
        check(Role.EDITOR.canEditData() && Role.EDITOR.canDeleteData()
                && Role.EDITOR.canBackup() && !Role.EDITOR.canRestore() && !Role.EDITOR.canViewLogs(),
                "编辑员权限边界不正确");
        check(!Role.VIEWER.canEditData() && !Role.VIEWER.canDeleteData()
                && !Role.VIEWER.canBackup() && !Role.VIEWER.canRestore() && !Role.VIEWER.canViewLogs(),
                "访客不应有写权限");
    }

    private static void csvRoundtrip() throws Exception {
        Fish tricky = new Fish("T-01", "测试鱼", "Testus, \"quoted\"", "测试科", "近岸",
                12.5, "第一行\n第二行,带逗号 \"引号\"", "https://example.com/a?x=1&y=2");
        String csv = FishStore.toCsv(List.of(tricky));
        List<Fish> parsed = FishStore.fromCsv(csv);
        check(parsed.size() == 1, "CSV 应解析出一条记录");
        Fish actual = parsed.get(0);
        check(actual.id().equals(tricky.id()), "编号往返不一致");
        check(actual.scientificName().equals(tricky.scientificName()), "学名中的引号/逗号往返不一致");
        check(actual.notes().equals(tricky.notes()), "多行笔记往返不一致");
        check(actual.maxLengthCm() != null && actual.maxLengthCm() == 12.5, "体长往返不一致");

        Path dir = Files.createTempDirectory("oceanfish-csv-");
        try {
            Path file = dir.resolve("fish.csv");
            FishStore.save(file, List.of(tricky));
            check(Files.exists(file) && Files.size(file) > 0, "保存后文件应存在且非空");
            List<Fish> loaded = FishStore.load(file);
            check(loaded.size() == 1 && loaded.get(0).notes().equals(tricky.notes()), "文件保存/加载不一致");
        } finally {
            deleteTree(dir);
        }
    }

    private static void csvRejectsDuplicate() throws Exception {
        String header = "编号,中文名,学名,所属科,主要生境,最大体长(cm),物种笔记,来源";
        String row = "F0001,大黄鱼,Larimichthys crocea,石首鱼科,近岸,80,测试,";
        boolean rejected = false;
        try {
            FishStore.fromCsv(header + "\n" + row + "\n" + row + "\n");
        } catch (IOException expected) {
            rejected = true;
            check(expected.getMessage().contains("重复"), "重复编号错误信息应包含“重复”");
        }
        check(rejected, "重复编号的 CSV 应被拒绝");

        boolean badColumn = false;
        try {
            FishStore.fromCsv(header + "\nF0001,只有两列\n");
        } catch (IOException expected) {
            badColumn = true;
        }
        check(badColumn, "列数不足的 CSV 应被拒绝");
    }

    private static void validator() throws Exception {
        List<Fish> existing = SampleData.fish();
        Fish valid = new Fish("F0101", "测试鱼", "Testus testus", "测试科", "近岸", 33.0, "备注", "");
        FishValidator.validate(existing, valid, null);

        boolean duplicate = false;
        try {
            FishValidator.validate(existing,
                    new Fish("f0001", "重复", "Testus testus", "测试科", "近岸", 1.0, "", ""), null);
        } catch (ValidationException expected) {
            duplicate = true;
            check(expected.errors().stream().anyMatch(text -> text.contains("编号")), "重复编号错误信息缺失");
        }
        check(duplicate, "重复编号（忽略大小写）应校验失败");

        boolean blank = false;
        try {
            FishValidator.validate(existing,
                    new Fish("F0102", " ", "Testus testus", "测试科", "近岸", 1.0, "", ""), null);
        } catch (ValidationException expected) {
            blank = true;
        }
        check(blank, "空白中文名应校验失败");

        boolean badSource = false;
        try {
            FishValidator.validate(existing,
                    new Fish("F0103", "来源测试", "Testus testus", "测试科", "近岸", 1.0, "", "not-a-url"), null);
        } catch (ValidationException expected) {
            badSource = true;
        }
        check(badSource, "非法来源 URL 应校验失败");

        check(FishValidator.nextId(existing).equals("F0011"), "nextId 应为 F0011");
    }

    private static void queriesFilterSort() {
        List<Fish> all = SampleData.fish();
        check(FishQueries.filter(all, "大黄鱼", "全部科", "全部生境").size() == 1, "关键词查询大黄鱼应命中 1 条");
        check(FishQueries.filter(all, "", "鲷科", "全部生境").size() == 2, "鲷科应命中 2 条");
        check(FishQueries.filter(all, "", "全部科", "礁区").size() == 4, "礁区应命中 4 条");
        check(FishQueries.filter(all, "不存在的鱼", "全部科", "全部生境").isEmpty(), "无结果查询应为空");

        List<Fish> asc = FishQueries.sorted(all, "最大体长", false);
        assertUnknownLast(asc);
        assertKnownOrder(asc, false);

        List<Fish> desc = FishQueries.sorted(all, "最大体长", true);
        assertUnknownLast(desc);
        assertKnownOrder(desc, true);

        List<Fish> byName = FishQueries.sorted(all, "中文名", false);
        check(byName.size() == all.size(), "按中文名排序不应丢记录");
    }

    private static void stats() {
        Stats stats = Stats.of(SampleData.fish());
        check(stats.total() == 10, "总条数应为 10");
        check(stats.familyCount() == stats.byFamily().size(), "科数量与分组数不一致");
        check(stats.habitatCount() == stats.byHabitat().size(), "生境数量与分组数不一致");
        check(stats.byFamily().stream().mapToInt(Stats.Count::count).sum() == 10, "科分组计数之和应为 10");
        check(stats.byHabitat().stream().mapToInt(Stats.Count::count).sum() == 10, "生境分组计数之和应为 10");
        check(Stats.of(List.of()).total() == 0, "空数据统计应为 0");
    }

    private static void tableModel() {
        FishTableModel model = new FishTableModel();
        model.setRows(SampleData.fish());
        check(model.getRowCount() == 10, "表格模型应有 10 行");
        check(model.getColumnCount() == 6, "表格模型应有 6 列");
        check("F0001".equals(model.getValueAt(0, 0)), "第一行编号应为 F0001");
        check(model.indexOf("f0001") == 0, "indexOf 应忽略大小写");
        check(model.get(99) == null, "越界访问应返回 null");
    }

    private static void serviceCrudExportBackup() throws Exception {
        Path dir = Files.createTempDirectory("oceanfish-service-");
        try {
            FishService service = new FishService(
                    dir.resolve("fish.csv"), dir.resolve("comments.csv"), dir.resolve("audit.csv"));
            service.loadInitial();
            check(service.fish().size() == 10, "首次启动应生成 10 条演示数据");
            check(!service.isDirty(), "首次生成演示数据后不应为未保存状态");
            service.setCurrentUser(new User("admin", "管理员", Role.ADMIN));

            Fish draft = new Fish("F0011", "自检鱼", "Testus testus", "测试科", "近岸", 20.0,
                    "自检新增", "https://example.com");
            service.add(draft);
            check(service.fish().size() == 11 && service.isDirty(), "新增后应为 11 条且未保存");
            service.save(service.path());
            check(!service.isDirty(), "保存后应清除未保存标记");

            FishService reopened = new FishService(dir.resolve("fish.csv"), dir.resolve("comments.csv"),
                    dir.resolve("audit.csv"));
            reopened.loadInitial();
            Fish loaded = reopened.fish().stream()
                    .filter(fish -> fish.id().equals("F0011")).findFirst().orElseThrow();
            check(loaded.chineseName().equals("自检鱼"), "保存后重新加载数据不一致");

            service.update("F0011", new Fish("F0011", "自检鱼改", "Testus testus", "测试科", "近岸",
                    21.0, "已修改", ""));
            check(service.fish().stream().anyMatch(fish -> fish.chineseName().equals("自检鱼改")), "修改未生效");

            service.addComment("F0011", "这是一条自检批注");
            check(service.commentsFor("F0011").size() == 1, "批注应写入并可按鱼查询");
            check(Files.exists(dir.resolve("comments.csv")), "批注文件应存在");

            Path export = dir.resolve("export.csv");
            service.export(export, service.fish().subList(0, 2));
            check(FishStore.load(export).size() == 2, "导出当前结果应只写 2 条");
            boolean refused = false;
            try {
                service.export(service.path(), service.fish());
            } catch (IOException expected) {
                refused = true;
            }
            check(refused, "导出不应允许覆盖当前编辑文件");

            Path backup = service.backup();
            check(Files.exists(backup), "备份文件应存在");
            String deletedId = service.fish().get(0).id();
            int before = service.fish().size();
            service.delete(deletedId);
            check(service.fish().size() == before - 1, "删除后条数应减一");
            Path safety = service.restore(backup);
            check(Files.exists(safety), "恢复前自动备份应存在");
            check(service.fish().stream().anyMatch(fish -> fish.id().equals(deletedId)), "恢复后应找回删除的记录");
            check(service.isDirty(), "恢复后应标记为未保存");
            check(service.auditLog().entries().stream().map(AuditEntry::action)
                    .anyMatch(action -> action.contains("备份")), "审计日志应包含备份操作");
        } finally {
            deleteTree(dir);
        }
    }

    private static void protocol() throws Exception {
        String line = Protocol.encode("CHAT", "张三,李四", "第一行\n第二行", "12:00:00");
        check(!line.contains("\n") && !line.contains("\r"), "协议行不能包含原始换行");
        List<String> fields = Protocol.decode(line);
        check(fields.size() == 4, "协议字段数不正确");
        check(fields.get(0).equals("CHAT"), "协议命令不正确");
        check(fields.get(2).equals("第一行 第二行"), "协议换行应被压成空格以保证单行协议");
        check(Protocol.decode(Protocol.encode("PING")).get(0).equals("PING"), "PING 编解码失败");

        boolean rejected = false;
        try {
            Protocol.decode("BROKEN");
        } catch (ProtocolException expected) {
            rejected = true;
        }
        check(rejected, "缺少版本前缀的消息应被拒绝");
    }

    private static void collaborationRoundtrip() throws Exception {
        Path dir = Files.createTempDirectory("oceanfish-net-");
        DemoFishServer server = null;
        FishClient client = null;
        Thread serverThread = null;
        try {
            Path data = dir.resolve("server-fish.csv");
            FishStore.save(data, SampleData.fish().subList(0, 2));
            Path log = dir.resolve("server.log");
            int port = freePort();
            server = new DemoFishServer(port, data, log);
            DemoFishServer runningServer = server;
            serverThread = new Thread(() -> {
                try {
                    runningServer.start();
                } catch (IOException exception) {
                    // 测试结束关闭 ServerSocket 时会正常抛出，仅记录非预期错误
                    if (!exception.getMessage().contains("Socket closed")) {
                        System.err.println("演示服务器异常结束：" + exception.getMessage());
                    }
                }
            }, "selftest-server");
            serverThread.setDaemon(true);
            serverThread.start();

            TestListener listener = new TestListener();
            client = new FishClient(listener);
            IOException last = null;
            for (int attempt = 0; attempt < 60; attempt++) {
                try {
                    client.connect("127.0.0.1", port, "自检客户端", "管理员");
                    last = null;
                    break;
                } catch (IOException exception) {
                    last = exception;
                    Thread.sleep(50);
                }
            }
            if (last != null) {
                throw new IOException("无法连接演示服务器：" + last.getMessage(), last);
            }
            check(listener.connected.await(3, TimeUnit.SECONDS), "未收到连接成功回调");
            client.requestRefresh();
            check(listener.snapshot.await(5, TimeUnit.SECONDS), "未收到共享资料快照");
            check(listener.fish.size() == 2, "服务器快照应有 2 条资料");

            client.sendChat("自检消息");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < deadline) {
                String lastMessage = listener.chatMessage.get();
                if (lastMessage != null && lastMessage.contains("自检消息")) {
                    break;
                }
                Thread.sleep(20);
            }
            check(listener.chatMessage.get() != null
                    && listener.chatMessage.get().contains("自检消息"), "聊天内容不一致");

            check(Files.exists(log), "服务器日志文件应存在");
            String logText = Files.readString(log, StandardCharsets.UTF_8);
            check(logText.contains("自检客户端"), "服务器日志应记录客户端昵称");

            client.disconnect();
            check(listener.disconnected.await(3, TimeUnit.SECONDS), "未收到断开回调");
            client = null;
        } finally {
            if (client != null) {
                client.disconnect();
            }
            if (server != null) {
                server.stop();
            }
            if (serverThread != null) {
                serverThread.join(1500);
            }
            deleteTree(dir);
        }
    }

    private static void assertUnknownLast(List<Fish> fish) {
        boolean sawUnknown = false;
        for (Fish item : fish) {
            if (item.maxLengthCm() == null) {
                sawUnknown = true;
            } else if (sawUnknown) {
                throw new AssertionError("未知体长应始终排在最后：" + item.id());
            }
        }
    }

    private static void assertKnownOrder(List<Fish> fish, boolean descending) {
        List<Double> lengths = fish.stream().map(Fish::maxLengthCm)
                .filter(value -> value != null).toList();
        List<Double> copy = new ArrayList<>(lengths);
        if (descending) {
            copy.sort(Comparator.reverseOrder());
        } else {
            copy.sort(Comparator.naturalOrder());
        }
        check(lengths.equals(copy), "体长数值排序不正确（descending=" + descending + "）");
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (var walk = Files.walk(root)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static void test(String name, ThrowingRunnable action) {
        try {
            action.run();
            passed++;
            System.out.println("[PASS] " + name);
        } catch (Throwable error) {
            failed++;
            System.out.println("[FAIL] " + name + " -> " + error);
            error.printStackTrace(System.out);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static final class TestListener implements FishClient.Listener {
        private final CountDownLatch connected = new CountDownLatch(1);
        private final CountDownLatch disconnected = new CountDownLatch(1);
        private final CountDownLatch snapshot = new CountDownLatch(1);
        private final CountDownLatch chat = new CountDownLatch(1);
        private final AtomicReference<String> chatMessage = new AtomicReference<>();
        private volatile List<Fish> fish = List.of();

        @Override
        public void onConnected(String message) {
            connected.countDown();
        }

        @Override
        public void onDisconnected(String reason) {
            disconnected.countDown();
        }

        @Override
        public void onSnapshot(List<Fish> fish) {
            this.fish = List.copyOf(fish);
            snapshot.countDown();
        }

        @Override
        public void onChat(String user, String text, String time) {
            chatMessage.set(user + " " + time + " " + text);
            chat.countDown();
        }

        @Override
        public void onNotice(String text) {
            // 测试不强制等待通知
        }

        @Override
        public void onError(String message) {
            System.err.println("客户端错误：" + message);
        }
    }
}
