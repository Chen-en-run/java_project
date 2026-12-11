package com.fishscience.persistence;

import com.fishscience.model.Fish;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** 单次提交的不可变快照；数据库扩展时可映射为同一事务中的多张表。 */
public record RepositoryState(long revision, List<Fish> fishes,
                              List<StoredComment> comments, List<StoredAuditEntry> auditEntries) {
    public RepositoryState {
        if (revision < 0) {
            throw new IllegalArgumentException("revision must not be negative");
        }
        Objects.requireNonNull(fishes, "fishes");
        fishes = fishes.stream().map(RepositoryState::copyFish).toList();
        comments = List.copyOf(comments);
        auditEntries = List.copyOf(auditEntries);
        Set<String> fishIds = new HashSet<>();
        for (Fish fish : fishes) {
            if (!fishIds.add(StateValidation.key(fish.getId()))) {
                throw new IllegalArgumentException("duplicate fish id: " + fish.getId());
            }
        }
        Set<String> commentIds = new HashSet<>();
        for (StoredComment comment : comments) {
            if (!commentIds.add(StateValidation.key(comment.id()))) {
                throw new IllegalArgumentException("duplicate comment id: " + comment.id());
            }
            if (!fishIds.contains(StateValidation.key(comment.fishId()))) {
                throw new IllegalArgumentException("comment refers to missing fish: " + comment.fishId());
            }
        }
    }

    private static Fish copyFish(Fish fish) {
        Objects.requireNonNull(fish, "fish");
        // 只读取一次 getter 并构造基础类型，隔离调用方的可变 Fish 子类。
        Fish copy = new Fish(fish.getId(), fish.getNameCn(), fish.getScientificName(),
                fish.getFamily(), fish.getHabitat(), fish.getMaxLengthCm(),
                fish.getSourceRef(), fish.getDescription());
        StateValidation.identifier(copy.getId(), "id");
        StateValidation.required(copy.getNameCn(), "nameCn");
        StateValidation.required(copy.getScientificName(), "scientificName");
        StateValidation.required(copy.getFamily(), "family");
        StateValidation.required(copy.getHabitat(), "habitat");
        StateValidation.required(copy.getDescription(), "description");
        StateValidation.source(copy.getSourceRef());
        StateValidation.length(copy.getMaxLengthCm());
        return copy;
    }
}
