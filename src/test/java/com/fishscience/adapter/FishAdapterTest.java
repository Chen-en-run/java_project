package com.fishscience.adapter;

import com.fishscience.model.Fish;
import com.fishscience.repository.FishFileRepository;

import java.math.BigDecimal;

public final class FishAdapterTest {
    private FishAdapterTest() {
    }

    public static void main(String[] args) throws Exception {
        for (Fish source : FishFileRepository.loadDefault().findAll()) {
            com.oceanfish.model.Fish client = FishAdapter.toClient(source);
            Fish restored = FishAdapter.toBackend(client);
            check(source.getId().equals(restored.getId()), "id mapping");
            check(source.getNameCn().equals(restored.getNameCn()), "Chinese name mapping");
            check(source.getScientificName().equals(restored.getScientificName()), "scientific name mapping");
            check(source.getFamily().equals(restored.getFamily()), "family mapping");
            check(source.getHabitat().equals(restored.getHabitat()), "habitat mapping");
            check(source.getSourceRef().equals(restored.getSourceRef()), "source must not map to description");
            check(source.getDescription().equals(restored.getDescription()), "description mapping");
            check(source.getMaxLengthCm() == null ? restored.getMaxLengthCm() == null
                    : source.getMaxLengthCm().compareTo(restored.getMaxLengthCm()) == 0, "length mapping");
        }
        Fish special = new Fish("X", "测试", "Testus", "科", "近岸", new BigDecimal("12.345"),
                "https://example.com/?a=1&b=2", "说明,\"引用\"\n第二行");
        Fish roundtrip = FishAdapter.toBackend(FishAdapter.toClient(special));
        check(roundtrip.getDescription().equals(special.getDescription()), "multiline text");
        check(roundtrip.getSourceRef().equals(special.getSourceRef()), "URL mapping");
        check(roundtrip.getMaxLengthCm().compareTo(special.getMaxLengthCm()) == 0, "decimal mapping");
        expectInvalid(() -> FishAdapter.toBackend(new com.oceanfish.model.Fish(
                "X", "测试", "Testus", "科", "海", Double.NaN, "说明", "https://example.com")));
        expectInvalid(() -> FishAdapter.toClient(new Fish("X", "测试", "Testus", "科", "海",
                new BigDecimal("1E-1000"), "https://example.com", "说明")));
        expectInvalid(() -> FishAdapter.toClient(new Fish("X", "测试", "Testus", "科", "海",
                new BigDecimal("10001"), "https://example.com", "说明")));
        System.out.println("FishAdapter tests passed.");
    }

    private static void expectInvalid(Runnable action) {
        try {
            action.run();
            throw new AssertionError("expected invalid length to fail");
        } catch (IllegalArgumentException expected) {
            // Invalid values must not be converted to unknown or zero.
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}