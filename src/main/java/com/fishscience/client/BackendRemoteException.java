package com.fishscience.client;

import java.io.IOException;
import java.util.Objects;

/** 服务器稳定错误码；不将远端业务拒绝误报为网络断开。 */
public final class BackendRemoteException extends IOException {
    private static final long serialVersionUID = 1L;
    private final String code;

    public BackendRemoteException(String code, String message) {
        super(message);
        this.code = Objects.requireNonNull(code, "code");
    }

    public String code() {
        return code;
    }
}