package com.fishscience.service;

import com.fishscience.model.Fish;
import java.util.List;

public record FishComparison(long revision, Fish left, Fish right, List<String> differentFields) {
    public FishComparison {
        differentFields = List.copyOf(differentFields);
    }
}