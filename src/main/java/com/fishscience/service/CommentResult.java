package com.fishscience.service;

import com.fishscience.persistence.StoredComment;

public record CommentResult(long revision, StoredComment comment) { }