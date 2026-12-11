package com.fishscience.repository;

import java.io.IOException;

public class FishDataLoadException extends IOException {
    public FishDataLoadException(String message) {
        super(message);
    }

    public FishDataLoadException(String message, Throwable cause) {
        super(message, cause);
    }
}
