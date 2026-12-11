package com.fishscience.server;

import com.fishscience.protocol.NetworkProtocol;

/** 单实例网络资源上限；零端口通过 BackendServer 的绑定地址配置。 */
public record ServerOptions(int maxConnections, int maxFrameBytes, int handshakeTimeoutMillis,
                            int frameTimeoutMillis, int writeTimeoutMillis,
                            int outboundQueueCapacity, int maxOutboundBytes) {
    public ServerOptions {
        if (maxConnections <= 0 || maxFrameBytes < 128 || maxFrameBytes > NetworkProtocol.MAX_FRAME_BYTES
                || handshakeTimeoutMillis <= 0 || frameTimeoutMillis <= 0 || writeTimeoutMillis <= 0
                || outboundQueueCapacity <= 0 || maxOutboundBytes < (long) maxFrameBytes + 1) {
            throw new IllegalArgumentException("Invalid server resource limits");
        }
    }

    public static ServerOptions defaults() {
        return new ServerOptions(64, NetworkProtocol.MAX_FRAME_BYTES, 5000, 10000, 5000, 32,
                16 * 1024 * 1024);
    }
}