package com.fishscience.protocol;

/** 与 DATA_CHANGED 可共享版本，不能只按版本去重而丢掉批注通知；空 fishId 表示全部失效。 */
public record CommentsChangedEvent(long revision, String fishId) {
    public CommentsChangedEvent {
        if (revision < 0 || fishId == null || (!fishId.isEmpty() && !fishId.matches("[A-Za-z0-9_-]{1,20}"))) {
            throw new IllegalArgumentException("Invalid comments change event");
        }
    }
}