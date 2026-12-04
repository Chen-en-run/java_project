package com.oceanfish.service;

import java.util.List;

/**
 * 表单校验失败。消息按条目换行，方便直接显示在对话框里。
 */
public class ValidationException extends Exception {
    private static final long serialVersionUID = 1L;

    private final List<String> errors;

    public ValidationException(List<String> errors) {
        super(String.join("\n", errors));
        this.errors = List.copyOf(errors);
    }

    public List<String> errors() {
        return errors;
    }
}
