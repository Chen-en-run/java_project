package com.oceanfish.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 基于完整工作数据计算的统计结果，不受当前查询条件影响。
 */
public record Stats(
        int total,
        int familyCount,
        int habitatCount,
        List<Count> byFamily,
        List<Count> byHabitat
) {
    public Stats {
        byFamily = List.copyOf(byFamily);
        byHabitat = List.copyOf(byHabitat);
    }

    public record Count(String name, int count) {
    }

    public static Stats of(List<Fish> fish) {
        Map<String, Integer> families = new LinkedHashMap<>();
        Map<String, Integer> habitats = new LinkedHashMap<>();
        for (Fish item : fish) {
            if (!item.family().isBlank()) {
                families.merge(item.family(), 1, Integer::sum);
            }
            if (!item.habitat().isBlank()) {
                habitats.merge(item.habitat(), 1, Integer::sum);
            }
        }
        return new Stats(
                fish.size(),
                families.size(),
                habitats.size(),
                sorted(families),
                sorted(habitats)
        );
    }

    private static List<Count> sorted(Map<String, Integer> source) {
        List<Count> result = new ArrayList<>();
        source.forEach((name, count) -> result.add(new Count(name, count)));
        result.sort(Comparator
                .comparingInt(Count::count).reversed()
                .thenComparing(Count::name, String.CASE_INSENSITIVE_ORDER));
        return result;
    }
}
