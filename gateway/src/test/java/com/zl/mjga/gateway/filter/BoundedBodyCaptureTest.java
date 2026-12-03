package com.zl.mjga.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;

import io.netty.buffer.PooledByteBufAllocator;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.core.io.buffer.NettyDataBuffer;
import org.springframework.core.io.buffer.NettyDataBufferFactory;

/**
 * 有界响应体捕获测试：捕获不能消费缓冲区，超出上限的内容只计长度
 *
 * @author roc
 * @since 2026/12/4
 */
class BoundedBodyCaptureTest {

    @Test
    void capture_givenNettyBuffer_shouldNotMoveReadPosition() {
        NettyDataBufferFactory factory = new NettyDataBufferFactory(PooledByteBufAllocator.DEFAULT);
        NettyDataBuffer buffer = factory.allocateBuffer(5);
        buffer.write("hello".getBytes(StandardCharsets.UTF_8));
        BoundedBodyCapture capture = new BoundedBodyCapture(64);

        capture.capture(buffer);

        // 捕获只是"偷看"：分片还要原样写给客户端，读指针必须留在原处
        assertThat(buffer.readableByteCount()).isEqualTo(5);
        byte[] remaining = new byte[5];
        buffer.read(remaining);
        assertThat(new String(remaining, StandardCharsets.UTF_8)).isEqualTo("hello");
        buffer.release();

        assertThat(capture.content()).isEqualTo("hello");
        assertThat(capture.totalBytes()).isEqualTo(5);
        assertThat(capture.isTruncated()).isFalse();
    }

    @Test
    void capture_givenDefaultBuffer_shouldNotMoveReadPosition() {
        DataBuffer buffer =
                DefaultDataBufferFactory.sharedInstance.wrap(
                        "hello".getBytes(StandardCharsets.UTF_8));
        BoundedBodyCapture capture = new BoundedBodyCapture(64);

        capture.capture(buffer);

        assertThat(buffer.readableByteCount()).isEqualTo(5);
        assertThat(capture.content()).isEqualTo("hello");
    }

    @Test
    void capture_givenChunksAcrossLimit_shouldKeepOnlyFirstBytes() {
        BoundedBodyCapture capture = new BoundedBodyCapture(5);

        capture.capture(
                DefaultDataBufferFactory.sharedInstance.wrap(
                        "ab".getBytes(StandardCharsets.UTF_8)));
        capture.capture(
                DefaultDataBufferFactory.sharedInstance.wrap(
                        "cdef".getBytes(StandardCharsets.UTF_8)));
        capture.capture(
                DefaultDataBufferFactory.sharedInstance.wrap(
                        "gh".getBytes(StandardCharsets.UTF_8)));

        assertThat(capture.content()).isEqualTo("abcde");
        assertThat(capture.totalBytes()).isEqualTo(8);
        assertThat(capture.isTruncated()).isTrue();
    }

    @Test
    void capture_givenMultibyteCharacterSplitAcrossChunks_shouldDecodeAfterJoining() {
        BoundedBodyCapture capture = new BoundedBodyCapture(64);
        byte[] chinese = "中".getBytes(StandardCharsets.UTF_8);

        // "中" 的三个字节被拆在两个分片里：按分片各自解码会得到乱码
        capture.capture(DefaultDataBufferFactory.sharedInstance.wrap(new byte[] {chinese[0]}));
        capture.capture(
                DefaultDataBufferFactory.sharedInstance.wrap(new byte[] {chinese[1], chinese[2]}));

        assertThat(capture.content()).isEqualTo("中");
    }

    @Test
    void toString_givenTruncatedContent_shouldAppendMarker() {
        BoundedBodyCapture capture = new BoundedBodyCapture(3);
        capture.capture(
                DefaultDataBufferFactory.sharedInstance.wrap(
                        "abcdef".getBytes(StandardCharsets.UTF_8)));

        assertThat(capture.toString()).contains("abc").contains("truncated").contains("6 bytes");
    }
}
