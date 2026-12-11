package com.fishscience.service;

import com.fishscience.model.Fish;
import java.util.List;

/** 只返回可公开的鱼类快照与版本，不泄漏管理员审计记录。 */
public record FishResult(long revision, List<Fish> fishes) {
    public FishResult {
        fishes = List.copyOf(fishes);
    }
}