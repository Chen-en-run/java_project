package com.fishscience.persistence;

public record StoredComment(String id, String fishId, String author, String role,
                            String createdAt, String text) {
    public StoredComment {
        StateValidation.identifier(id, "comment.id");
        StateValidation.identifier(fishId, "comment.fishId");
        StateValidation.required(author, "comment.author");
        StateValidation.required(role, "comment.role");
        StateValidation.required(createdAt, "comment.createdAt");
        StateValidation.required(text, "comment.text");
    }
}
