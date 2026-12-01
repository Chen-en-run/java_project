package com.oceanfish.service;

import com.oceanfish.data.AuditLog;
import com.oceanfish.data.CommentStore;
import com.oceanfish.data.FishStore;
import com.oceanfish.data.SampleData;
import com.oceanfish.model.AuditEntry;
import com.oceanfish.model.Comment;
import com.oceanfish.model.Fish;
import com.oceanfish.model.Role;
import com.oceanfish.model.Stats;
import com.oceanfish.model.User;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 本地工作区的业务门面：文件、CRUD、备份、批注和操作记录。
 */
public final class FishService {
    private static final DateTimeFormatter BACKUP_TIME =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");

    private final Path homeDir;
    private final Path commentsPath;
    private final Path backupDir;
    private final CommentStore commentStore;
    private final AuditLog audit;
    private final List<Fish> fish = new ArrayList<>();
    private final List<Comment> comments = new ArrayList<>();

    private Path path;
    private boolean dirty;
    private User currentUser = new User("local", "本地用户", Role.EDITOR);

    public FishService(Path fishPath, Path commentsPath, Path auditPath) {
        Path absolute = fishPath.toAbsolutePath().normalize();
        this.path = absolute;
        this.homeDir = absolute.getParent() == null ? Path.of(".").toAbsolutePath() : absolute.getParent();
        this.commentsPath = commentsPath.toAbsolutePath().normalize();
        this.backupDir = homeDir.resolve("backups");
        this.commentStore = new CommentStore(this.commentsPath);
        this.audit = new AuditLog(auditPath.toAbsolutePath().normalize());
        try {
            comments.addAll(commentStore.load());
        } catch (IOException ex) {
            System.err.println("读取批注失败：" + ex.getMessage());
        }
    }

    /**
     * 首次启动：有文件就读文件，没有就写入演示数据。
     */
    public void loadInitial() throws IOException {
        if (Files.exists(path)) {
            fish.clear();
            fish.addAll(FishStore.load(path));
            dirty = false;
        } else {
            fish.clear();
            fish.addAll(SampleData.fish());
            try {
                FishStore.save(path, fish);
                dirty = false;
                log("初始化", "写入演示数据：" + path.getFileName());
            } catch (IOException ex) {
                dirty = true;
                System.err.println("演示数据写入失败，可继续在内存中操作：" + ex.getMessage());
            }
        }
    }

    public List<Fish> fish() {
        return List.copyOf(fish);
    }

    public List<Comment> comments() {
        return List.copyOf(comments);
    }

    public List<Comment> commentsFor(String fishId) {
        return comments.stream().filter(comment -> comment.fishId().equals(fishId)).toList();
    }

    public Path path() {
        return path;
    }

    public boolean isDirty() {
        return dirty;
    }

    public void setCurrentUser(User user) {
        if (user != null) {
            this.currentUser = user;
        }
    }

    public User currentUser() {
        return currentUser;
    }

    public AuditLog auditLog() {
        return audit;
    }

    public void newFile() {
        fish.clear();
        path = null;
        dirty = true;
        log("新建", "新建空白工作区");
    }

    public void open(Path newPath) throws IOException {
        List<Fish> loaded = FishStore.load(newPath);
        fish.clear();
        fish.addAll(loaded);
        path = newPath.toAbsolutePath().normalize();
        dirty = false;
        log("打开", newPath.getFileName().toString());
    }

    public void save(Path target) throws IOException {
        FishStore.save(target, fish);
        path = target.toAbsolutePath().normalize();
        dirty = false;
        log("保存", path.getFileName().toString());
    }

    public void export(Path target) throws IOException {
        export(target, fish);
    }

    /**
     * 导出“当前显示结果”，而不是完整工作数据；不改变当前编辑文件。
     */
    public void export(Path target, List<Fish> records) throws IOException {
        Path absolute = target.toAbsolutePath().normalize();
        if (path != null && path.toAbsolutePath().normalize().equals(absolute)) {
            throw new IOException("导出文件不能覆盖当前正在编辑的文件，请换一个文件名");
        }
        FishStore.save(absolute, records);
        log("导出", absolute.getFileName() + "（" + records.size() + " 条当前结果）");
    }

    public Path backup() throws IOException {
        Files.createDirectories(backupDir);
        Path target = backupDir.resolve("fish-backup-"
                + LocalDateTime.now().format(BACKUP_TIME) + ".csv");
        FishStore.save(target, fish);
        log("备份", target.getFileName().toString());
        return target;
    }

    public Path restore(Path backupFile) throws IOException {
        List<Fish> loaded = FishStore.load(backupFile);
        Path safety = backup();
        fish.clear();
        fish.addAll(loaded);
        dirty = true;
        log("恢复", backupFile.getFileName() + "（恢复前自动备份：" + safety.getFileName() + "）");
        return safety;
    }

    public Optional<Path> latestBackup() throws IOException {
        if (!Files.isDirectory(backupDir)) {
            return Optional.empty();
        }
        try (var stream = Files.list(backupDir)) {
            return stream
                    .filter(file -> file.getFileName().toString().startsWith("fish-backup-"))
                    .filter(file -> file.getFileName().toString().endsWith(".csv"))
                    .max(Comparator.comparing(file -> file.getFileName().toString()));
        }
    }

    public Path backupDirectory() {
        return backupDir;
    }

    public void add(Fish draft) throws ValidationException {
        FishValidator.validate(fish, draft, null);
        fish.add(draft);
        dirty = true;
        log("新增", draft.id() + " " + draft.chineseName());
    }

    public void update(String originalId, Fish draft) throws ValidationException {
        FishValidator.validate(fish, draft, originalId);
        int index = indexOf(originalId);
        if (index < 0) {
            throw new ValidationException(List.of("找不到要修改的记录：" + originalId));
        }
        Fish old = fish.get(index);
        fish.set(index, draft);
        dirty = true;
        log("修改", originalId + " " + old.chineseName() + " → " + draft.chineseName());
    }

    public void delete(String id) {
        int index = indexOf(id);
        if (index < 0) {
            return;
        }
        Fish removed = fish.remove(index);
        dirty = true;
        log("删除", removed.id() + " " + removed.chineseName());
    }

    public Comment addComment(String fishId, String text) throws IOException {
        if (indexOf(fishId) < 0) {
            throw new IOException("找不到鱼类记录：" + fishId);
        }
        String trimmed = text == null ? "" : text.trim();
        if (trimmed.isEmpty()) {
            throw new IOException("批注内容不能为空");
        }
        if (trimmed.length() > 1000) {
            throw new IOException("批注不能超过 1000 个字符");
        }
        Comment comment = Comment.create(fishId, currentUser.displayName(), currentUser.role().label(), trimmed);
        comments.add(comment);
        commentStore.save(comments);
        log("批注", fishId + "：" + trimmed.substring(0, Math.min(40, trimmed.length())));
        return comment;
    }

    public Stats stats() {
        return Stats.of(fish);
    }

    public void note(String action, String detail) {
        log(action, detail);
    }

    private void log(String action, String detail) {
        audit.add(AuditEntry.create(currentUser.displayName(), action, detail));
    }

    public Path homeDirectory() {
        return homeDir;
    }

    private int indexOf(String id) {
        if (id == null) {
            return -1;
        }
        for (int i = 0; i < fish.size(); i++) {
            if (fish.get(i).id().equalsIgnoreCase(id)) {
                return i;
            }
        }
        return -1;
    }
}
