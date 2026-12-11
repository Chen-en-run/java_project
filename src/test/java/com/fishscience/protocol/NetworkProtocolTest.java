package com.fishscience.protocol;

import com.fishscience.auth.AuthenticatedUser;
import com.fishscience.auth.Role;
import com.fishscience.auth.SecurityEvent;
import com.fishscience.model.Fish;
import com.fishscience.persistence.StoredAuditEntry;
import com.fishscience.persistence.StoredComment;
import com.fishscience.service.BackupResult;
import com.fishscience.service.ChatMessage;
import com.fishscience.service.CommentResult;
import com.fishscience.service.ExportResult;
import com.fishscience.service.FishComparison;
import com.fishscience.service.FishDetail;
import com.fishscience.service.FishQuery;
import com.fishscience.service.FishResult;
import com.fishscience.service.FishStatistics;
import com.fishscience.service.RestoreResult;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

public final class NetworkProtocolTest {
    private NetworkProtocolTest() { }

    public static void main(String[] args) throws Exception {
        testEnvelopes();
        testStrictEncoding();
        testFishAndQuery();
        testBusinessResults();
        testLogsAndIdentity();
        testInvalidPayloads();
        System.out.println("NetworkProtocolTest: 6 groups passed.");
    }

    private static Fish fish() {
        return new Fish("F1", "鱼", "Testus", "科", "海", new BigDecimal("1.00000000000000000001"),
                "https://example.org/?a=1&b=2", "引号\"逗号,\nCR\r\n 🐟");
    }

    private static void testEnvelopes() throws Exception {
        for (List<String> values : List.of(List.<String>of(), List.of(""), List.of("", ""),
                List.of("a,b", "\"", "\r\n", "🐟"))) {
            check(NetworkProtocol.unpack(NetworkProtocol.pack(values)).equals(values), "field count and content preserved");
            var request = NetworkProtocol.decodeRequest(NetworkProtocol.request("req-1", "LOGIN", values));
            check(request.arguments().equals(values), "request payload preserved");
            var response = NetworkProtocol.decodeResponse(NetworkProtocol.response("req-1", true, "OK", values));
            check(response.success() && response.id().equals("req-1") && response.fields().equals(values), "response mapping");
        }
        check(!NetworkProtocol.decodeRequest(NetworkProtocol.request("secret", "LOGIN", List.of("user", "private-pass")))
                .toString().contains("private-pass"), "request diagnostic must redact arguments");
        check(NetworkProtocol.decodeResponse(NetworkProtocol.response("r", false, "FORBIDDEN", List.of("Denied")))
                .code().equals("FORBIDDEN"), "stable remote error");
    }

    private static void testStrictEncoding() throws Exception {
        expectIo(() -> NetworkProtocol.unpack("/w=="));
        expectIo(() -> NetworkProtocol.unpack("not-base64!"));
        expectIo(() -> NetworkProtocol.strictUtf8(new byte[]{(byte) 0xC3, 0x28}));
        expectIo(() -> NetworkProtocol.pack(List.of("\uD800")));
        expectIo(() -> NetworkProtocol.parseLine("OCEANFISH/1,PING\n"));
        expectIo(() -> NetworkProtocol.parseLine("WRONG/1,PING"));
        expectIo(() -> NetworkProtocol.request("bad,id", "PING", List.of()));
        expectIo(() -> NetworkProtocol.decodeResponse("OCEANFISH/1,RESPONSE,r,OK,FORBIDDEN,"));
        expectIo(() -> NetworkProtocol.decodeRequest("OCEANFISH/1,REQUEST,r,PING"));
    }

    private static void testFishAndQuery() throws Exception {
        Fish restored = PayloadCodec.readFish(PayloadCodec.fish(fish()));
        check(restored.getMaxLengthCm().equals(fish().getMaxLengthCm()), "decimal precision");
        check(restored.getDescription().equals(fish().getDescription()), "multiline text");
        check(restored.getSourceRef().equals(fish().getSourceRef()), "source is not description");
        FishQuery query = new FishQuery("鱼", "科", "海", FishQuery.SortKey.MAX_LENGTH_CM, true);
        check(PayloadCodec.readQuery(PayloadCodec.query(query)).equals(query), "query mapping");
        FishResult result = PayloadCodec.readFishResult(PayloadCodec.fishResult(new FishResult(7, List.of(fish()))));
        check(result.revision() == 7 && result.fishes().size() == 1, "fish snapshot version");
        check(PayloadCodec.readFishResult(PayloadCodec.fishResult(new FishResult(8, List.of()))).fishes().isEmpty(), "empty snapshot");
    }

    private static void testBusinessResults() throws Exception {
        StoredComment comment = new StoredComment("C1", "F1", "访客", "VIEWER", "2026-12-11T08:00:00Z", "批注\r\n多行");
        FishDetail detail = PayloadCodec.readFishDetail(PayloadCodec.fishDetail(new FishDetail(2, fish(), List.of(comment))));
        check(detail.comments().equals(List.of(comment)) && detail.revision() == 2, "detail comments");
        FishComparison comparison = PayloadCodec.readFishComparison(PayloadCodec.fishComparison(
                new FishComparison(3, fish(), fish(), List.of("description"))));
        check(comparison.differentFields().equals(List.of("description")), "comparison fields");
        FishStatistics stats = new FishStatistics(3, 1, Map.of("科", 1), Map.of("海", 1));
        check(PayloadCodec.readFishStatistics(PayloadCodec.fishStatistics(stats)).equals(stats), "grouped totals");
        CommentResult added = new CommentResult(4, comment);
        check(PayloadCodec.readCommentResult(PayloadCodec.commentResult(added)).equals(added), "comment result");
        BackupResult backup = new BackupResult(5, "backup-id");
        check(PayloadCodec.readBackupResult(PayloadCodec.backupResult(backup)).equals(backup), "backup result");
        RestoreResult restored = new RestoreResult(6, "safety-id", 1);
        check(PayloadCodec.readRestoreResult(PayloadCodec.restoreResult(restored)).equals(restored), "restore result");
        ExportResult exported = new ExportResult(6, "header\n\"quoted\",🐟\n");
        check(PayloadCodec.readExportResult(PayloadCodec.exportResult(exported)).equals(exported), "CSV export content");
    }

    private static void testLogsAndIdentity() throws Exception {
        AuthenticatedUser user = new AuthenticatedUser("viewer", "访客", Role.VIEWER);
        check(PayloadCodec.readUser(PayloadCodec.user(user)).equals(user), "authenticated identity");
        ChatMessage chat = new ChatMessage("message-id", "viewer", "访客", Role.VIEWER, "now", "第一行\n第二行");
        check(PayloadCodec.readChatMessage(PayloadCodec.chatMessage(chat)).equals(chat), "chat metadata");
        List<StoredAuditEntry> audit = List.of(new StoredAuditEntry("now", "editor", "UPDATE", "细节\n第二行"));
        check(PayloadCodec.readAudit(PayloadCodec.audit(audit)).equals(audit), "audit content");
        List<SecurityEvent> security = List.of(new SecurityEvent("now", "admin", "LOGIN", "SUCCESS"));
        check(PayloadCodec.readSecurity(PayloadCodec.security(security)).equals(security), "security events");
        check(PayloadCodec.readStrings(PayloadCodec.strings(List.of("a", ""))).equals(List.of("a", "")), "string list");
    }

    private static void testInvalidPayloads() throws Exception {
        expectIo(() -> PayloadCodec.readFishResult(List.of("0", "999999999999999999999")));
        expectIo(() -> PayloadCodec.readFishResult(List.of("0", "1")));
        expectIo(() -> PayloadCodec.readFishResult(List.of("-1", "0")));
        expectIo(() -> PayloadCodec.readQuery(List.of("", "", "", "ID", "yes")));
        expectIo(() -> PayloadCodec.readFish(List.of("short")));
        List<String> hugeNumber = new java.util.ArrayList<>(PayloadCodec.fish(fish()));
        hugeNumber.set(5, "1".repeat(1025));
        expectIo(() -> PayloadCodec.readFish(hugeNumber));
        String csv = com.fishscience.exchange.FishCsvCodec.encode(List.of(fish()));
        expectIo(() -> com.fishscience.exchange.FishCsvCodec.decode(csv.replace(fish().getMaxLengthCm().toString(), "1".repeat(1025))));
        expectIo(() -> PayloadCodec.readUser(List.of("user", "User", "ROOT")));
        expectIo(() -> PayloadCodec.readFishStatistics(List.of("0", "1", "", "")));
        expectIo(() -> PayloadCodec.readAudit(List.of("1")));
        expectIo(() -> com.fishscience.exchange.FishCsvCodec.decode("x,".repeat(100_000)));
        expectIo(() -> NetworkProtocol.parseLine("OCEANFISH/1,PING," + ",".repeat(100_000)));
        expectIo(() -> NetworkProtocol.unpack(java.util.Base64.getEncoder().encodeToString("a\na".getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        String tooMany = NetworkProtocol.pack(java.util.Collections.nCopies(11, "x"));
        expectIo(() -> NetworkProtocol.decodeRequest(NetworkProtocol.encodeLine("REQUEST", "r", "PING", tooMany)));
    }

    private static void expectIo(Checked operation) throws Exception {
        try { operation.run(); } catch (IOException expected) { return; }
        throw new AssertionError("Expected protocol failure");
    }

    private static void check(boolean condition, String message) {
        if (!condition) { throw new AssertionError(message); }
    }

    @FunctionalInterface
    private interface Checked { void run() throws Exception; }
}