package com.fishscience.persistence;

import com.fishscience.model.Fish;
import java.io.IOException;
import java.util.List;

@FunctionalInterface
public interface InitialDataLoader {
    List<Fish> load() throws IOException;
}
