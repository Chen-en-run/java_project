package com.fishscience.service;

public record RestoreResult(long revision, String safetyBackupId, int fishCount) { }