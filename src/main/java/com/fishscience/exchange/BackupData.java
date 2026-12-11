package com.fishscience.exchange;

import com.fishscience.model.Fish;
import com.fishscience.persistence.RepositoryState;
import com.fishscience.persistence.StoredComment;

import java.util.List;

/** 业务备份仅包含鱼类与批注；不携带账号、审计历史或运行版本。 */
public record BackupData(List<Fish> fishes, List<StoredComment> comments) {
    public BackupData {
        RepositoryState validated = new RepositoryState(0, fishes, comments, List.of());
        fishes = validated.fishes();
        comments = validated.comments();
    }
}