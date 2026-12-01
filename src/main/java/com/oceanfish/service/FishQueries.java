package com.oceanfish.service;

import com.oceanfish.model.Fish;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 查询/排序逻辑独立于界面，便于自测。统计则始终使用完整工作数据（Stats.of）。
 */
public final class FishQueries {
    private FishQueries() {
    }

    public static List<Fish> filter(List<Fish> source, String keyword, String family, String habitat) {
        String needle = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        String familyValue = family == null ? "" : family.trim();
        String habitatValue = habitat == null ? "" : habitat.trim();

        return source.stream()
                .filter(fish -> familyValue.isEmpty() || familyValue.startsWith("全部")
                        || fish.family().equals(familyValue))
                .filter(fish -> habitatValue.isEmpty() || habitatValue.startsWith("全部")
                        || fish.habitat().equals(habitatValue))
                .filter(fish -> needle.isEmpty() || searchable(fish).contains(needle))
                .toList();
    }

    private static String searchable(Fish fish) {
        return (fish.id() + " " + fish.chineseName() + " " + fish.scientificName() + " "
                + fish.family() + " " + fish.habitat() + " " + fish.notes() + " " + fish.source())
                .toLowerCase(Locale.ROOT);
    }

    public static List<Fish> sorted(List<Fish> source, String key, boolean descending) {
        List<Fish> result = new ArrayList<>(source);
        String sortKey = key == null ? "编号" : key;
        if ("最大体长".equals(sortKey) || "体长".equals(sortKey)) {
            Comparator<Fish> unknownLast = Comparator.comparing(fish -> fish.maxLengthCm() == null);
            Comparator<Fish> length = Comparator.comparingDouble(
                    fish -> fish.maxLengthCm() == null ? 0.0 : fish.maxLengthCm());
            if (descending) {
                length = length.reversed();
            }
            result.sort(unknownLast
                    .thenComparing(length)
                    .thenComparing(Fish::id, String.CASE_INSENSITIVE_ORDER));
            return result;
        }

        Collator collator = Collator.getInstance(Locale.CHINA);
        Comparator<Fish> comparator;
        switch (sortKey) {
            case "中文名" -> comparator = Comparator.comparing(Fish::chineseName, collator);
            case "学名" -> comparator = Comparator.comparing(Fish::scientificName, collator);
            case "所属科" -> comparator = Comparator.comparing(Fish::family, collator);
            case "主要生境" -> comparator = Comparator.comparing(Fish::habitat, collator);
            default -> comparator = Comparator.comparing(Fish::id, String.CASE_INSENSITIVE_ORDER);
        }
        if (descending) {
            comparator = comparator.reversed();
        }
        result.sort(comparator.thenComparing(Fish::id, String.CASE_INSENSITIVE_ORDER));
        return result;
    }
}
