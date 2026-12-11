package com.fishscience.service;

import com.fishscience.model.Fish;
import com.fishscience.persistence.StoredComment;
import java.util.List;

public record FishDetail(long revision, Fish fish, List<StoredComment> comments) {
    public FishDetail {
        comments = List.copyOf(comments);
    }
}