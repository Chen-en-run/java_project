package com.fishscience.model;

import java.math.BigDecimal;
import java.util.Objects;

public abstract class AbstractFish {
    private final String id;
    private final String nameCn;
    private final String scientificName;
    private final String family;
    private final String habitat;
    private final BigDecimal maxLengthCm;
    private final String sourceRef;
    private final String description;

    protected AbstractFish(
            String id,
            String nameCn,
            String scientificName,
            String family,
            String habitat,
            BigDecimal maxLengthCm,
            String sourceRef,
            String description) {
        this.id = Objects.requireNonNull(id, "id");
        this.nameCn = Objects.requireNonNull(nameCn, "nameCn");
        this.scientificName = Objects.requireNonNull(scientificName, "scientificName");
        this.family = Objects.requireNonNull(family, "family");
        this.habitat = Objects.requireNonNull(habitat, "habitat");
        this.maxLengthCm = maxLengthCm;
        this.sourceRef = Objects.requireNonNull(sourceRef, "sourceRef");
        this.description = Objects.requireNonNull(description, "description");
    }

    public String getId() {
        return id;
    }

    public String getNameCn() {
        return nameCn;
    }

    public String getScientificName() {
        return scientificName;
    }

    public String getFamily() {
        return family;
    }

    public String getHabitat() {
        return habitat;
    }

    public BigDecimal getMaxLengthCm() {
        return maxLengthCm;
    }

    public String getSourceRef() {
        return sourceRef;
    }

    public String getDescription() {
        return description;
    }
}
