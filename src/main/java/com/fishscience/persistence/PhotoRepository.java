package com.fishscience.persistence;

import com.fishscience.model.FishPhoto;
import java.io.IOException;
import java.util.Optional;

@FunctionalInterface
public interface PhotoRepository {
    Optional<FishPhoto> find(String fishId, String scientificName) throws IOException;
}
