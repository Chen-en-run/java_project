package com.fishscience.service;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public record FishStatistics(long revision, int total, Map<String, Integer> byFamily,
                             Map<String, Integer> byHabitat) {
    public FishStatistics {
        byFamily = Collections.unmodifiableMap(new LinkedHashMap<>(byFamily));
        byHabitat = Collections.unmodifiableMap(new LinkedHashMap<>(byHabitat));
    }
}