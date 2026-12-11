package com.fishscience.protocol;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/** 有界行读取。握手从调用起计时，普通帧从首字节起计时，逐字节到达不能延长截止时间。 */
public final class FrameReader {
    private final BufferedInputStream input;
    private final int maxFrameBytes;

    public FrameReader(InputStream input, int maxFrameBytes) {
        if (maxFrameBytes < 1 || maxFrameBytes > NetworkProtocol.MAX_FRAME_BYTES) {
            throw new IllegalArgumentException("Frame limit must be within 1..8 MiB");
        }
        this.input = new BufferedInputStream(Objects.requireNonNull(input, "input"));
        this.maxFrameBytes = maxFrameBytes;
    }

    public String readLine(Socket socket, int frameTimeoutMillis) throws IOException {
        return readLine(socket, frameTimeoutMillis, true);
    }

    public String readLine(Socket socket, int frameTimeoutMillis, boolean waitForFirstByte) throws IOException {
        if (frameTimeoutMillis < 1) {
            throw new IllegalArgumentException("Frame timeout must be positive");
        }
        long budget = TimeUnit.MILLISECONDS.toNanos(frameTimeoutMillis);
        long deadline = waitForFirstByte ? 0 : System.nanoTime() + budget;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(Math.min(maxFrameBytes, 1024));
        int currentTimeout = -1;
        while (true) {
            if (socket.isClosed()) {
                throw new IOException("Connection is closed");
            }
            long remaining = deadline == 0 ? budget : deadline - System.nanoTime();
            if (remaining <= 0) {
                throw new SocketTimeoutException("Protocol frame deadline exceeded");
            }
            int timeout = deadline == 0 ? 1000
                    : (int) Math.max(1, Math.min(1000, TimeUnit.NANOSECONDS.toMillis(remaining)));
            if (timeout != currentTimeout) {
                socket.setSoTimeout(timeout);
                currentTimeout = timeout;
            }
            final int value;
            try {
                value = input.read();
            } catch (SocketTimeoutException ex) {
                continue; // 绝对截止时间由上方检查，而不是每次读取重置。
            }
            if (value == -1) {
                if (bytes.size() != 0) {
                    throw new EOFException("Connection ended inside a protocol frame");
                }
                return null;
            }
            if (deadline == 0) {
                deadline = System.nanoTime() + budget;
            }
            if (value == '\n') {
                byte[] frame = bytes.toByteArray();
                if (frame.length > 0 && frame[frame.length - 1] == '\r') {
                    frame = java.util.Arrays.copyOf(frame, frame.length - 1);
                }
                return NetworkProtocol.strictUtf8(frame);
            }
            if (bytes.size() >= maxFrameBytes) {
                throw new IOException("Protocol frame exceeds byte limit");
            }
            bytes.write(value);
        }
    }
}