package com.fishscience.client;

/** 客户端资源与超时边界；请求超时不代表服务器已经回滚。 */
public record ClientOptions(int connectTimeoutMillis, int requestTimeoutMillis, int maxFrameBytes,
                            int maxPendingRequests, int outboundQueueCapacity, int maxOutboundBytes,
                            int writeTimeoutMillis, int callbackQueueCapacity) {
    public ClientOptions {
        if (connectTimeoutMillis < 1 || requestTimeoutMillis < 1 || maxFrameBytes < 128
                || maxFrameBytes > com.fishscience.protocol.NetworkProtocol.MAX_FRAME_BYTES || maxPendingRequests < 1 || outboundQueueCapacity < 1 || (long) maxOutboundBytes < (long) maxFrameBytes + 1
                || writeTimeoutMillis < 1 || callbackQueueCapacity < 1) {
            throw new IllegalArgumentException("Client limits must be positive; outbound budget must hold a frame");
        }
    }

    public static ClientOptions defaults() {
        return new ClientOptions(3500, 5000, 8 * 1024 * 1024, 64, 32,
                16 * 1024 * 1024, 5000, 64);
    }
}