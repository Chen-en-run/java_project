package com.oceanfish.model;

import java.util.Locale;

/**
 * 一条海洋鱼类资料，对应数据文件中的标准八列。
 */
public record Fish(
        String id,
        String chineseName,
        String scientificName,
        String family,
        String habitat,
        Double maxLengthCm,
        String notes,
        String source
) {
    public Fish {
        id = normalize(id);
        chineseName = normalize(chineseName);
        scientificName = normalize(scientificName);
        family = normalize(family);
        habitat = normalize(habitat);
        notes = normalize(notes);
        source = normalize(source);
        if (maxLengthCm != null && (maxLengthCm <= 0 || maxLengthCm > 10_000)) {
            throw new IllegalArgumentException("最大体长需大于 0 且不超过 10000 cm");
        }
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim();
    }

    /** 表格和对比窗口使用的体长文本，未知体长显示为“未知”。 */
    public String lengthValue() {
        return maxLengthCm == null ? "未知" : String.format(Locale.ROOT, "%.1f", maxLengthCm);
    }

    public String lengthWithUnit() {
        return maxLengthCm == null ? "未知" : String.format(Locale.ROOT, "%.1f cm", maxLengthCm);
    }

    public String displayName() {
        if (!chineseName.isBlank()) {
            return chineseName;
        }
        return id.isBlank() ? "未命名资料" : id;
    }

    @Override
    public String toString() {
        return displayName() + "（" + id + "）";
    }
}
