package com.fishscience.persistence;

import java.io.IOException;

public final class RevisionConflictException extends IOException {
    private static final long serialVersionUID = 1L;
    private final long expectedRevision;
    private final long actualRevision;

    public RevisionConflictException(long expectedRevision, long actualRevision) {
        super("Revision conflict: expected " + expectedRevision + ", actual " + actualRevision);
        this.expectedRevision = expectedRevision;
        this.actualRevision = actualRevision;
    }

    public long expectedRevision() { return expectedRevision; }
    public long actualRevision() { return actualRevision; }
}
