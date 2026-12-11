package com.fishscience.adapter;

import com.fishscience.model.Fish;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * 后端领域模型与现有 Swing 模型的边界适配，按字段名称映射，避免来源与描述列互换。
 * 后端存储始终保留 BigDecimal；Double 仅用于现有客户端接口。
 */
public final class FishAdapter {
    private FishAdapter() {
    }

    public static com.oceanfish.model.Fish toClient(Fish fish) {
        Objects.requireNonNull(fish, "fish");
        BigDecimal length = fish.getMaxLengthCm();
        Double clientLength = null;
        if (length != null) {
            if (length.signum() <= 0 || length.compareTo(BigDecimal.valueOf(10_000)) > 0) {
                throw new IllegalArgumentException("Length is outside the Swing client's supported range");
            }
            clientLength = length.doubleValue();
            if (!Double.isFinite(clientLength) || clientLength <= 0) {
                throw new IllegalArgumentException("Length cannot be represented by the Swing client");
            }
        }
        return new com.oceanfish.model.Fish(
                fish.getId(), fish.getNameCn(), fish.getScientificName(), fish.getFamily(),
                fish.getHabitat(), clientLength, fish.getDescription(), fish.getSourceRef());
    }

    public static Fish toBackend(com.oceanfish.model.Fish fish) {
        Objects.requireNonNull(fish, "fish");
        Double length = fish.maxLengthCm();
        if (length != null && (!Double.isFinite(length) || length <= 0 || length > 10_000)) {
            throw new IllegalArgumentException("Length must be finite and within the client's supported range");
        }
        return new Fish(
                fish.id(), fish.chineseName(), fish.scientificName(), fish.family(), fish.habitat(),
                length == null ? null : BigDecimal.valueOf(length), fish.source(), fish.notes());
    }
}