/**
 * Tencent is pleased to support the open source community by making Tars available.
 *
 * Copyright (C) 2016 THL A29 Limited, a Tencent company. All rights reserved.
 *
 * Licensed under the BSD 3-Clause License (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://opensource.org/licenses/BSD-3-Clause
 *
 * Unless required by applicable law or agreed to in writing, software distributed
 * under the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR
 * CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */
package com.qq.tars.support.push;

import com.qq.tars.client.push.PushCallbackDispatcher;
import com.qq.tars.common.util.Constants;
import com.qq.tars.protocol.util.TarsHelper;
import com.qq.tars.rpc.netty.TarsDecoder;
import com.qq.tars.rpc.netty.TarsEncoder;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.rpc.protocol.tars.TarsServantResponse;
import com.qq.tars.transport.DnsResolver;
import com.qq.tars.transport.TransportConfig;
import com.qq.tars.transport.TransportEndpoint;
import com.qq.tars.transport.netty.NettyTransportSupport;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.UnpooledByteBufAllocator;
import io.netty.channel.*;
import io.netty.channel.socket.SocketChannel;
import io.netty.handler.timeout.IdleStateEvent;
import io.netty.handler.timeout.IdleStateHandler;
import io.netty.util.ReferenceCountUtil;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Server-to-client Push protocol server (aligned with TarsRust {@code PushServer} and TarsGo {@code push.Server}).
 *
 * <p>Wire format:
 * <ul>
 *   <li>Client handshake/requests use framed Tars {@code RequestPacket}
 *       ({@code sFuncName = "push"} for connect, {@code "tars_ping"} for keep-alive).</li>
 *   <li>Server replies with framed {@code ResponsePacket} matching {@code iRequestId}.</li>
 *   <li>Server-initiated push frames use framed {@code ResponsePacket} with {@code iRequestId = 0}
 *       and payload in {@code sBuffer}.</li>
 *   <li>Graceful shutdown broadcasts {@code ResponsePacket} with {@code iRequestId = 0}
 *       and {@code sResultDesc = "_reconnect_"}.</li>
 * </ul>
 */
public class PushServer implements AutoCloseable {
    private static final Logger logger = Logger.getLogger(PushServer.class.getName());

    private final TransportEndpoint bindEndpoint;
    private final PushServerHandler handler;
    private final AtomicLong nextConnId = new AtomicLong(1);
    private final ConcurrentHashMap<Long, ConnectionEntry> conns = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Channel, ConnectionEntry> channelIndex = new ConcurrentHashMap<>();
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private volatile DnsResolver dnsResolver;
    private volatile long idleTimeoutMs = 0L;
    private volatile EventLoopGroup bossGroup;
    private volatile EventLoopGroup workerGroup;
    private volatile Channel serverChannel;
    private volatile InetSocketAddress resolvedBindAddress;

    public PushServer(String host, int port, PushServerHandler handler) {
        this(TransportEndpoint.ofTcp(host, port), handler, null);
    }

    public PushServer(String address, PushServerHandler handler) {
        this(TransportEndpoint.parseHostPort(address), handler, null);
    }

    public PushServer(InetSocketAddress bindAddress, PushServerHandler handler) {
        Objects.requireNonNull(bindAddress, "bindAddress");
        this.bindEndpoint = TransportEndpoint.ofTcp(bindAddress.getHostString(), bindAddress.getPort());
        this.resolvedBindAddress = bindAddress;
        this.handler = Objects.requireNonNull(handler, "handler");
    }

    public PushServer(TransportEndpoint bindEndpoint, PushServerHandler handler, DnsResolver dnsResolver) {
        this.bindEndpoint = Objects.requireNonNull(bindEndpoint, "bindEndpoint");
        this.handler = Objects.requireNonNull(handler, "handler");
        this.dnsResolver = dnsResolver;
    }

    /**
     * Configure a custom {@link DnsResolver} used to resolve the local bind host.
     */
    public PushServer setDnsResolver(DnsResolver dnsResolver) {
        this.dnsResolver = dnsResolver;
        return this;
    }

    /**
     * Configure optional connection idle timeout in milliseconds ({@code <= 0} disables idle closing).
     */
    public PushServer setIdleTimeoutMs(long idleTimeoutMs) {
        this.idleTimeoutMs = idleTimeoutMs;
        return this;
    }

    /**
     * Bind and start listening for push client connections.
     */
    public void start() {
        if (!started.compareAndSet(false, true)) {
            return;
        }
        if (closed.get()) {
            throw new IllegalStateException("PushServer is already closed");
        }

        TransportConfig transportConfig = TransportConfig.builder()
                .bossThreads(1)
                .ioThreads(Constants.DEFAULT_CORE_POOL_SIZE)
                .reuseAddress(true)
                .tcpNoDelay(true)
                .keepAlive(true)
                .dnsResolver(dnsResolver)
                .build();

        bossGroup = NettyTransportSupport.newEventLoopGroup(transportConfig.getBossThreads(), "TarsPushServerBoss");
        workerGroup = NettyTransportSupport.newEventLoopGroup(transportConfig.getIoThreads(), "TarsPushServerWorker");

        PushServerChannelHandler channelHandler = new PushServerChannelHandler();
        ServerBootstrap bootstrap = NettyTransportSupport.createServerBootstrap(
                bossGroup,
                workerGroup,
                transportConfig,
                new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        ChannelPipeline p = ch.pipeline();
                        p.addLast("decoder", new TarsDecoder(StandardCharsets.UTF_8, true, true));
                        p.addLast("encoder", new TarsEncoder(StandardCharsets.UTF_8));
                        long idle = idleTimeoutMs;
                        if (idle > 0) {
                            p.addLast("idle", new IdleStateHandler(0, 0, idle, TimeUnit.MILLISECONDS));
                        }
                        p.addLast("handler", channelHandler);
                    }
                });

        try {
            InetSocketAddress bindAddress = resolvedBindAddress;
            if (bindAddress == null) {
                DnsResolver effectiveResolver = dnsResolver != null ? dnsResolver : NettyTransportSupport.defaultDnsResolver();
                bindAddress = NettyTransportSupport.resolveBindAddress(
                        bindEndpoint.getHost(),
                        bindEndpoint.getPort(),
                        effectiveResolver);
                resolvedBindAddress = bindAddress;
            }
            ChannelFuture future = bootstrap.bind(bindAddress).syncUninterruptibly();
            serverChannel = future.channel();
            logger.log(Level.INFO, "[tars] PushServer listening on {0}", getLocalAddress());
        } catch (IOException e) {
            started.set(false);
            NettyTransportSupport.shutdownGracefully(bossGroup);
            NettyTransportSupport.shutdownGracefully(workerGroup);
            throw new IllegalStateException("Failed to resolve PushServer bind address: " + bindEndpoint, e);
        } catch (RuntimeException e) {
            started.set(false);
            NettyTransportSupport.shutdownGracefully(bossGroup);
            NettyTransportSupport.shutdownGracefully(workerGroup);
            throw e;
        }
    }

    /**
     * Alias for {@link #start()}.
     */
    public void bind() {
        start();
    }

    /**
     * Encode a push payload as a framed Tars {@code ResponsePacket} with {@code iRequestId = 0}.
     */
    public static byte[] encodePushPacket(byte[] data) {
        return encodeResponsePacket(TarsServantResponse.createPushResponse(data));
    }

    /**
     * Encode a graceful-disconnect {@code _reconnect_} notification frame.
     */
    public static byte[] encodeClosePacket() {
        return encodeResponsePacket(TarsServantResponse.createReconnectResponse());
    }

    private static byte[] encodeResponsePacket(TarsServantResponse response) {
        TarsEncoder encoder = new TarsEncoder(StandardCharsets.UTF_8);
        ByteBuf buf = null;
        try {
            buf = encoder.encodeResponse(UnpooledByteBufAllocator.DEFAULT, response);
            byte[] bytes = new byte[buf.readableBytes()];
            buf.getBytes(buf.readerIndex(), bytes);
            return bytes;
        } catch (com.qq.tars.client.rpc.ProtocolException e) {
            throw new IllegalStateException("Failed to encode Tars push response packet", e);
        } finally {
            if (buf != null) {
                ReferenceCountUtil.release(buf);
            }
        }
    }

    /**
     * Push {@code data} to a specific connected client identified by {@code connId}.
     *
     * @throws IOException if the connection does not exist or is closed
     */
    public void send(long connId, byte[] data) throws IOException {
        ConnectionEntry entry = conns.get(connId);
        if (entry == null || !entry.channel.isActive()) {
            throw new IOException("Push connection closed or not found: connId=" + connId);
        }
        TarsServantResponse pushPacket = TarsServantResponse.createPushResponse(data);
        entry.channel.writeAndFlush(pushPacket);
    }

    /**
     * Push {@code data} directly to the client represented by {@code ctx} (aligned with TarsGo {@code push.Send(ctx, data)}).
     */
    public void send(PushContext ctx, byte[] data) throws IOException {
        Objects.requireNonNull(ctx, "ctx");
        send(ctx.getConnId(), data);
    }

    /**
     * Push {@code data} asynchronously to a specific connected client identified by {@code connId}.
     */
    public CompletableFuture<Void> sendAsync(long connId, byte[] data) {
        CompletableFuture<Void> future = new CompletableFuture<>();
        ConnectionEntry entry = conns.get(connId);
        if (entry == null || !entry.channel.isActive()) {
            future.completeExceptionally(new IOException("Push connection closed or not found: connId=" + connId));
            return future;
        }
        TarsServantResponse pushPacket = TarsServantResponse.createPushResponse(data);
        entry.channel.writeAndFlush(pushPacket).addListener((ChannelFutureListener) cf -> {
            if (cf.isSuccess()) {
                future.complete(null);
            } else {
                future.completeExceptionally(cf.cause() != null ? cf.cause() : new IOException("Push write failed"));
            }
        });
        return future;
    }

    /**
     * Push {@code data} asynchronously to the client represented by {@code ctx}.
     */
    public CompletableFuture<Void> sendAsync(PushContext ctx, byte[] data) {
        Objects.requireNonNull(ctx, "ctx");
        return sendAsync(ctx.getConnId(), data);
    }

    /**
     * Broadcast {@code data} to all currently connected clients.
     *
     * @return number of active connections queued for delivery
     */
    public int broadcast(byte[] data) {
        byte[] payload = data != null ? data : new byte[0];
        int count = 0;
        for (ConnectionEntry entry : conns.values()) {
            if (entry.channel.isActive()) {
                entry.channel.writeAndFlush(TarsServantResponse.createPushResponse(payload));
                count++;
            }
        }
        return count;
    }

    /**
     * Snapshot list of all currently connected {@code connId} values.
     */
    public List<Long> getConnectedIds() {
        return new ArrayList<>(conns.keySet());
    }

    /**
     * Current number of active push connections.
     */
    public int getConnectionCount() {
        return conns.size();
    }

    /**
     * Whether server shutdown has been initiated.
     */
    public boolean isClosed() {
        return closed.get();
    }

    /**
     * Actual bound local socket address (useful when binding to ephemeral port {@code 0}).
     */
    public InetSocketAddress getLocalAddress() {
        Channel ch = serverChannel;
        if (ch != null && ch.localAddress() instanceof InetSocketAddress) {
            return (InetSocketAddress) ch.localAddress();
        }
        return resolvedBindAddress;
    }

    /**
     * Actual bound port number.
     */
    public int getPort() {
        InetSocketAddress addr = getLocalAddress();
        return addr != null ? addr.getPort() : bindEndpoint.getPort();
    }

    /**
     * Gracefully shut down the push server, broadcasting {@code _reconnect_} to all connected clients.
     */
    public void shutdown() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        try {
            List<ChannelFuture> closeFutures = new ArrayList<>();
            for (ConnectionEntry entry : conns.values()) {
                Channel ch = entry.channel;
                if (ch.isActive()) {
                    ChannelFuture wf = ch.writeAndFlush(TarsServantResponse.createReconnectResponse());
                    wf.addListener(ChannelFutureListener.CLOSE);
                    closeFutures.add(wf);
                }
            }
            for (ChannelFuture cf : closeFutures) {
                cf.awaitUninterruptibly(1000, TimeUnit.MILLISECONDS);
            }
        } catch (Throwable t) {
            logger.log(Level.WARNING, "[tars] error broadcasting _reconnect_ on PushServer shutdown", t);
        }

        try {
            Channel ch = serverChannel;
            if (ch != null) {
                ch.close().syncUninterruptibly();
            }
        } catch (Throwable t) {
            logger.log(Level.WARNING, "[tars] error closing PushServer channel", t);
        }

        NettyTransportSupport.shutdownGracefully(bossGroup);
        NettyTransportSupport.shutdownGracefully(workerGroup);
    }

    @Override
    public void close() {
        shutdown();
    }

    private static final class ConnectionEntry {
        final long connId;
        final Channel channel;
        final PushContext context;
        final AtomicBoolean connectedSeen = new AtomicBoolean(false);

        ConnectionEntry(long connId, Channel channel) {
            this.connId = connId;
            this.channel = channel;
            this.context = new PushContext(connId, channel);
        }
    }

    @ChannelHandler.Sharable
    private final class PushServerChannelHandler extends SimpleChannelInboundHandler<TarsServantRequest> {

        @Override
        public void channelActive(ChannelHandlerContext ctx) throws Exception {
            long connId = nextConnId.getAndIncrement();
            ConnectionEntry entry = new ConnectionEntry(connId, ctx.channel());
            conns.put(connId, entry);
            channelIndex.put(ctx.channel(), entry);
            super.channelActive(ctx);
        }

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, TarsServantRequest request) {
            ConnectionEntry entry = channelIndex.get(ctx.channel());
            if (entry == null) {
                return;
            }
            if (request.getRet() != TarsHelper.SERVERSUCCESS) {
                TarsServantResponse errRsp = new TarsServantResponse(request.getRequestId());
                errRsp.setVersion(request.getVersion() != 0 ? request.getVersion() : TarsHelper.VERSION);
                errRsp.setPacketType(request.getPacketType());
                errRsp.setMessageType(request.getMessageType());
                errRsp.setRet(request.getRet());
                errRsp.setRemark("decode request package error");
                errRsp.setData(new byte[0]);
                errRsp.setCharsetName(StandardCharsets.UTF_8);
                ctx.channel().writeAndFlush(errRsp);
                return;
            }

            if (TarsHelper.isPing(request.getFunctionName())) {
                if (request.getPacketType() != TarsHelper.ONEWAY) {
                    TarsServantResponse rsp = createReply(request, new byte[0]);
                    ctx.channel().writeAndFlush(rsp);
                }
                return;
            }

            byte[] reqData = request.getData() != null ? request.getData() : new byte[0];
            boolean isConnect = !entry.connectedSeen.getAndSet(true)
                    || Constants.TARS_PUSH_FUNC.equals(request.getFunctionName());

            PushCallbackDispatcher.execute(() -> {
                byte[] replyPayload;
                try {
                    replyPayload = isConnect
                            ? handler.onConnect(entry.context, reqData)
                            : handler.onRequest(entry.context, reqData);
                } catch (Throwable t) {
                    logger.log(Level.WARNING, "[tars] PushServerHandler error on connId=" + entry.connId, t);
                    if (request.getPacketType() != TarsHelper.ONEWAY && ctx.channel().isActive()) {
                        TarsServantResponse errRsp = createReply(request, new byte[0]);
                        errRsp.setRet(TarsHelper.SERVERUNKNOWNERR);
                        errRsp.setRemark(t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
                        ctx.channel().writeAndFlush(errRsp);
                    }
                    return;
                }

                if (request.getPacketType() != TarsHelper.ONEWAY && ctx.channel().isActive()) {
                    TarsServantResponse rsp = createReply(request, replyPayload != null ? replyPayload : new byte[0]);
                    ctx.channel().writeAndFlush(rsp);
                }
            });
        }

        private TarsServantResponse createReply(TarsServantRequest request, byte[] payload) {
            TarsServantResponse rsp = new TarsServantResponse(request.getRequestId());
            rsp.setVersion(request.getVersion() != 0 ? request.getVersion() : TarsHelper.VERSION);
            rsp.setPacketType(request.getPacketType());
            rsp.setMessageType(request.getMessageType());
            rsp.setRet(TarsHelper.SERVERSUCCESS);
            rsp.setData(payload);
            rsp.setCharsetName(StandardCharsets.UTF_8);
            return rsp;
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) throws Exception {
            ConnectionEntry entry = channelIndex.remove(ctx.channel());
            if (entry != null) {
                conns.remove(entry.connId, entry);
                PushCallbackDispatcher.execute(() -> handler.onClose(entry.context));
            }
            super.channelInactive(ctx);
        }

        @Override
        public void userEventTriggered(ChannelHandlerContext ctx, Object evt) throws Exception {
            if (evt instanceof IdleStateEvent) {
                ctx.close();
            }
            super.userEventTriggered(ctx, evt);
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            logger.log(Level.FINE, "[tars] PushServer channel exception", cause);
            ctx.close();
        }
    }
}
