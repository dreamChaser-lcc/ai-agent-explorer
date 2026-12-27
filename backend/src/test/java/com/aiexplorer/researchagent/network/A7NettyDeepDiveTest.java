package com.aiexplorer.researchagent.network;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.netty.bootstrap.Bootstrap;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.CompositeByteBuf;
import io.netty.buffer.PooledByteBufAllocator;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.handler.codec.LengthFieldBasedFrameDecoder;
import io.netty.handler.codec.LengthFieldPrepender;
import io.netty.handler.codec.string.StringDecoder;
import io.netty.handler.codec.string.StringEncoder;

/**
 * A7 · Netty 4 底层核心机制实战单元测试（直接使用项目内置 Netty 4.1.132.Final）。
 *
 * <p>4 组测试分别直观验证：</p>
 * <ol>
 *   <li>{@code ByteBuf} 读写双指针（无需 {@code flip()}）、动态扩容与内存池引用计数释放；</li>
 *   <li>Netty 逻辑零拷贝：{@code CompositeByteBuf} 合并视图与 {@code slice()} 共享内存切片；</li>
 *   <li>{@code ChannelPipeline} 入站/出站洋葱执行顺序 + {@code LengthFieldBasedFrameDecoder} 自动解粘包/半包；</li>
 *   <li>真实主从 Reactor（{@code BossGroup} + {@code WorkerGroup}）TCP 长连接通信，印证单 Channel 绑定单 EventLoop 无锁串行。</li>
 * </ol>
 */
class A7NettyDeepDiveTest {

    @Test
    @DisplayName("1. ByteBuf 读写双指针（免 flip）、自动扩容与内存池引用计数释放")
    void shouldDemonstrateByteBufDualPointersAndPooledRelease() {
        // 从 Netty 分级内存池申请一块初始容量 8B 的堆外 DirectByteBuf
        ByteBuf buf = PooledByteBufAllocator.DEFAULT.directBuffer(8);
        try {
            assertThat(buf.readerIndex()).isEqualTo(0);
            assertThat(buf.writerIndex()).isEqualTo(0);
            assertThat(buf.refCnt()).isEqualTo(1);

            // 写入 12 字节：超过初始 8B 自动扩容，且只需直接 write，完全不用调 flip()！
            buf.writeCharSequence("Hello,Netty!", StandardCharsets.UTF_8);
            assertThat(buf.writerIndex()).isEqualTo(12);
            assertThat(buf.capacity()).isGreaterThanOrEqualTo(12);
            assertThat(buf.readableBytes()).isEqualTo(12);

            // 直接读取前 5 字节：仅推进 readerIndex，writerIndex 不变
            String firstPart = buf.readCharSequence(5, StandardCharsets.UTF_8).toString();
            assertThat(firstPart).isEqualTo("Hello");
            assertThat(buf.readerIndex()).isEqualTo(5);
            assertThat(buf.readableBytes()).isEqualTo(7);
        } finally {
            // ⚠️ 堆外池化 ByteBuf 用完必须 release() 归还内存池，否则会造成 DirectMemory OOM！
            buf.release();
        }
        assertThat(buf.refCnt()).isEqualTo(0);
    }

    @Test
    @DisplayName("2. Netty 逻辑零拷贝：CompositeByteBuf 拼包 + slice 切片共享底层内存")
    void shouldDemonstrateZeroCopyCompositeAndSlice() {
        ByteBuf header = Unpooled.copiedBuffer("HDR:", StandardCharsets.UTF_8);
        ByteBuf body = Unpooled.copiedBuffer("PAYLOAD", StandardCharsets.UTF_8);
        CompositeByteBuf composite = Unpooled.compositeBuffer();
        try {
            // true 表示自动推进 composite 的 writerIndex；底层只保存两个引用，0 字节物理拷贝！
            composite.addComponents(true, header, body);
            assertThat(composite.numComponents()).isEqualTo(2);
            assertThat(composite.toString(StandardCharsets.UTF_8)).isEqualTo("HDR:PAYLOAD");

            // slice 切片同样 0 物理拷贝：修改切片里第 0 个字节，原 body 内存会立刻同步变化
            ByteBuf sliced = body.slice(0, 3); // "PAY"
            sliced.setByte(0, 'B');            // 改为 "BAY"
            assertThat(body.toString(StandardCharsets.UTF_8)).isEqualTo("BAYLOAD");
        } finally {
            // composite.release() 会自动连带释放内部管理的 header 与 body
            composite.release();
        }
    }

    @Test
    @DisplayName("3. ChannelPipeline 入站/出站洋葱顺序 + LengthFieldBasedFrameDecoder 自动拆粘包与拼半包")
    void shouldDemonstratePipelineOrderAndFrameDecoding() {
        List<String> trace = new ArrayList<>();

        EmbeddedChannel channel = new EmbeddedChannel(
                // 入站第 1 站：4 字节长度头拆包器（最大帧 1KB，长度偏移 0，长度占 4B，解码后剥离 4B 长度头）
                new LengthFieldBasedFrameDecoder(1024, 0, 4, 0, 4),
                // 入站第 2 站：字节转 UTF-8 字符串
                new StringDecoder(StandardCharsets.UTF_8),
                // 出站第 1 站（尾 -> 头逆序执行）：把回写字符串编成 ByteBuf
                new StringEncoder(StandardCharsets.UTF_8),
                // 出站记录器：观察出站逆序
                new ChannelOutboundHandlerAdapter() {
                    @Override
                    public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
                        trace.add("OUT-1:" + msg);
                        super.write(ctx, msg, promise);
                    }
                },
                // 入站第 3 站：业务 Handler
                new ChannelInboundHandlerAdapter() {
                    @Override
                    public void channelRead(ChannelHandlerContext ctx, Object msg) {
                        trace.add("IN-BIZ:" + msg);
                        // 往通道写回响应，触发 Pipeline 出站链（从当前位置往 Head 方向逆序执行）
                        ctx.writeAndFlush("ECHO:" + msg);
                    }
                });

        try {
            // 故意构造极端 TCP 粘包 + 半包：把 "MSG-1" 完整帧 + "MSG-2" 的前半截粘在同一个 ByteBuf 里发入
            byte[] m1 = "MSG-1".getBytes(StandardCharsets.UTF_8);
            byte[] m2 = "MSG-2".getBytes(StandardCharsets.UTF_8);
            ByteBuf chunk1 = Unpooled.buffer();
            chunk1.writeInt(m1.length).writeBytes(m1);         // 完整第 1 帧
            chunk1.writeInt(m2.length).writeBytes(m2, 0, 2);   // 第 2 帧只到了前 2 字节（半包！）

            ByteBuf chunk2 = Unpooled.buffer();
            chunk2.writeBytes(m2, 2, m2.length - 2);           // 第 2 帧后半截稍后到达

            channel.writeInbound(chunk1);
            // 此时第 1 帧已立刻被解码并回写；第 2 帧因不完整被解码器暂存缓冲，绝不吐出半成品！
            assertThat(trace).containsExactly("IN-BIZ:MSG-1", "OUT-1:ECHO:MSG-1");

            channel.writeInbound(chunk2);
            // 后半截一到，解码器自动拼接完成并送入业务 Handler！
            assertThat(trace).containsExactly(
                    "IN-BIZ:MSG-1", "OUT-1:ECHO:MSG-1",
                    "IN-BIZ:MSG-2", "OUT-1:ECHO:MSG-2");

            ByteBuf out1 = channel.readOutbound();
            ByteBuf out2 = channel.readOutbound();
            assertThat(out1.toString(StandardCharsets.UTF_8)).isEqualTo("ECHO:MSG-1");
            assertThat(out2.toString(StandardCharsets.UTF_8)).isEqualTo("ECHO:MSG-2");
            out1.release();
            out2.release();
        } finally {
            channel.finishAndReleaseAll();
        }
    }

    @Test
    @DisplayName("4. 真实 Netty 主从 Reactor（BossGroup + WorkerGroup）TCP 长连接通信与单线程无锁串行印证")
    void shouldRunRealNettyMasterSlaveReactorTcpEcho() throws Exception {
        EventLoopGroup bossGroup = new NioEventLoopGroup(1);   // 主 Reactor：只管接新连接
        EventLoopGroup workerGroup = new NioEventLoopGroup(2); // 从 Reactor：负责所有读写编解码
        EventLoopGroup clientGroup = new NioEventLoopGroup(1);

        List<String> serverEventLoopThreads = new CopyOnWriteArrayList<>();
        BlockingQueue<String> clientReceived = new LinkedBlockingQueue<>();

        try {
            ServerBootstrap serverBootstrap = new ServerBootstrap()
                    .group(bossGroup, workerGroup)
                    .channel(NioServerSocketChannel.class)
                    .childHandler(new ChannelInitializer<SocketChannel>() {
                        @Override
                        protected void initChannel(SocketChannel ch) {
                            ch.pipeline()
                                    // 4 字节长度头自动拆包（防粘包/半包）与自动封帧
                                    .addLast(new LengthFieldBasedFrameDecoder(4096, 0, 4, 0, 4))
                                    .addLast(new LengthFieldPrepender(4))
                                    .addLast(new StringDecoder(StandardCharsets.UTF_8))
                                    .addLast(new StringEncoder(StandardCharsets.UTF_8))
                                    .addLast(new SimpleChannelInboundHandler<String>() {
                                        @Override
                                        protected void channelRead0(ChannelHandlerContext ctx, String msg) {
                                            // 记录每次处理请求的 Worker EventLoop 线程名
                                            String threadName = Thread.currentThread().getName();
                                            serverEventLoopThreads.add(threadName);
                                            ctx.writeAndFlush("OK[" + threadName + "]:" + msg);
                                        }
                                    });
                        }
                    });

            // 绑定端口 0 由 OS 随机分配空闲端口，杜绝端口冲突
            Channel serverChannel = serverBootstrap.bind("127.0.0.1", 0).sync().channel();
            int port = ((InetSocketAddress) serverChannel.localAddress()).getPort();

            Bootstrap clientBootstrap = new Bootstrap()
                    .group(clientGroup)
                    .channel(NioSocketChannel.class)
                    .handler(new ChannelInitializer<SocketChannel>() {
                        @Override
                        protected void initChannel(SocketChannel ch) {
                            ch.pipeline()
                                    .addLast(new LengthFieldBasedFrameDecoder(4096, 0, 4, 0, 4))
                                    .addLast(new LengthFieldPrepender(4))
                                    .addLast(new StringDecoder(StandardCharsets.UTF_8))
                                    .addLast(new StringEncoder(StandardCharsets.UTF_8))
                                    .addLast(new SimpleChannelInboundHandler<String>() {
                                        @Override
                                        protected void channelRead0(ChannelHandlerContext ctx, String msg) {
                                            clientReceived.offer(msg);
                                        }
                                    });
                        }
                    });

            Channel clientChannel = clientBootstrap.connect("127.0.0.1", port).sync().channel();
            // 复用同一条长连接连续发 3 条消息
            for (int i = 1; i <= 3; i++) {
                ChannelFuture f = clientChannel.writeAndFlush("PING-" + i).sync();
                assertThat(f.isSuccess()).isTrue();
            }

            List<String> replies = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                String reply = clientReceived.poll(3, TimeUnit.SECONDS);
                assertThat(reply).isNotNull().contains("PING-" + (i + 1));
                replies.add(reply);
            }

            // 核心印证：同一条长连接收到的 3 次请求，100% 由同一个 Worker EventLoop 线程无锁串行处理！
            assertThat(serverEventLoopThreads).hasSize(3);
            assertThat(serverEventLoopThreads.stream().distinct().count()).isEqualTo(1L);

            clientChannel.close().sync();
            serverChannel.close().sync();
        } finally {
            clientGroup.shutdownGracefully().syncUninterruptibly();
            workerGroup.shutdownGracefully().syncUninterruptibly();
            bossGroup.shutdownGracefully().syncUninterruptibly();
        }
    }
}
