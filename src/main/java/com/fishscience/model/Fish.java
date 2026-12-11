package com.fishscience.model;

import java.math.BigDecimal;

public class Fish extends AbstractFish {
    public Fish(
            String id,
            String nameCn,
            String scientificName,
            String family,
            String habitat,
            BigDecimal maxLengthCm,
            String sourceRef,
            String description) {
        super(id, nameCn, scientificName, family, habitat, maxLengthCm, sourceRef, description);
    }
}