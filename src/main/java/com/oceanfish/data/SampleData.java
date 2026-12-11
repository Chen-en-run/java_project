package com.oceanfish.data;

import com.fishscience.repository.FishFileRepository;
import com.oceanfish.model.Fish;

import java.io.IOException;
import java.util.List;

/** 演示数据统一来自随应用打包的真实资料，不另外维护一份数据。 */
public final class SampleData {
    private SampleData() {
    }

    public static List<Fish> fish() {
        try {
            return FishFileRepository.loadDefault().findAll().stream().map(item -> new Fish(
                    item.getId(), item.getNameCn(), item.getScientificName(), item.getFamily(), item.getHabitat(),
                    item.getMaxLengthCm() == null ? null : item.getMaxLengthCm().doubleValue(),
                    item.getDescription(), item.getSourceRef())).toList();
        } catch (IOException exception) {
            throw new IllegalStateException("无法读取打包的初始鱼类资料", exception);
        }
    }
}
