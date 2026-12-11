package com.fishscience.service;

/** 查询值来自客户端，排序键使用枚举，避免未知字段被静默解释。 */
public record FishQuery(String keyword, String family, String habitat, SortKey sortKey, boolean descending) {
    public enum SortKey { ID, NAME_CN, SCIENTIFIC_NAME, FAMILY, HABITAT, MAX_LENGTH_CM }

    public FishQuery {
        keyword = keyword == null ? "" : keyword.trim();
        family = family == null ? "" : family.trim();
        habitat = habitat == null ? "" : habitat.trim();
        sortKey = sortKey == null ? SortKey.ID : sortKey;
    }

    public static FishQuery all() {
        return new FishQuery("", "", "", SortKey.ID, false);
    }
}