package com.zl.mjga.gateway.filter;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.buffer.DataBuffer;

/**
 * 有界的响应体捕获器。
 *
 * <p>只保留前 {@code maxBytes} 字节，同时统计总长度。捕获时不持有、不消费原始 {@link DataBuffer}：
 * 读取用的是只读视图，不改变缓冲区的读指针，因此响应分片可以边到边地写给客户端， 流式响应（SSE、分块下载）不会被攒到结束才下发。
 *
 * @author roc
 * @since 2026/12/4
 */
final class BoundedBodyCapture {

    private final int maxBytes;

    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

    private long totalBytes = 0;

    BoundedBodyCapture(int maxBytes) {
        this.maxBytes = maxBytes;
    }

    /** 记录一个分片的内容；超出上限的部分只计入长度，不保留 */
    synchronized void capture(DataBuffer dataBuffer) {
        int readable = dataBuffer.readableByteCount();
        totalBytes += readable;
        int remaining = maxBytes - buffer.size();
        if (readable == 0 || remaining <= 0) {
            return;
        }
        int toCopy = Math.min(readable, remaining);
        ByteBuffer view = dataBuffer.asByteBuffer();
        byte[] chunk = new byte[toCopy];
        view.get(chunk);
        buffer.write(chunk, 0, toCopy);
    }

    /** 已保留的内容（UTF-8）；被截断时末尾可能出现不完整的字符 */
    synchronized String content() {
        return buffer.toString(StandardCharsets.UTF_8);
    }

    synchronized long totalBytes() {
        return totalBytes;
    }

    synchronized boolean isTruncated() {
        return totalBytes > buffer.size();
    }

    @Override
    public synchronized String toString() {
        return isTruncated()
                ? content() + "...(truncated, total " + totalBytes + " bytes)"
                : content();
    }
}
