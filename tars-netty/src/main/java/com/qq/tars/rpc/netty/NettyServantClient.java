package com.qq.tars.rpc.netty;

import com.qq.tars.client.ServantProxyConfig;
import com.qq.tars.client.push.PushCallback;
import com.qq.tars.client.rpc.ChannelHandler;
import com.qq.tars.client.rpc.*;
import com.qq.tars.common.util.Constants;
import com.qq.tars.protocol.util.TarsHelper;
import com.qq.tars.rpc.common.Url;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.transport.DnsResolver;
import com.qq.tars.transport.TransportConfig;
import com.qq.tars.transport.netty.NettyTransportSupport;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.*;
import io.netty.channel.socket.SocketChannel;
import io.netty.handler.flush.FlushConsolidationHandler;
import io.netty.handler.timeout.IdleStateHandler;
import io.netty.util.concurrent.ScheduledFuture;

import java.io.IOException;
import java.nio.charset.Charset;
import java.util.Collections;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

import static java.util.concurrent.TimeUnit.MILLISECONDS;

public class NettyServantClient implements RPCClient {
    private static final Logger logger = Logger.getLogger(NettyServantClient.class.getName());
    private static final byte[] EMPTY_BYTES = new byte[0];
    private volatile Channel channel;
    private final ServantProxyConfig servantProxyConfig;
    private final Url url;
    private final DnsResolver dnsResolver;
    private final AtomicBoolean isClosed = new AtomicBoolean(false);
    private final Object connectLock = new Object();
    private Bootstrap bootstrap;
    private final ChannelHandler channelHandler;
    private volatile PushCallback pushCallback;
    private volatile ScheduledFuture<?> keepAliveFuture;
    private volatile long keepAliveIntervalMs = Constants.DEFAULT_PUSH_KEEPALIVE_INTERVAL_MS;
    private final Object keepAliveLock = new Object();

    public NettyServantClient(Url url, ServantProxyConfig servantProxyConfig, ChannelHandler clientHandler) {
        this(url, servantProxyConfig, clientHandler, null);
    }

    public NettyServantClient(
            Url url,
            ServantProxyConfig servantProxyConfig,
            ChannelHandler clientHandler,
            DnsResolver dnsResolver) {
        this.channelHandler = clientHandler;
        this.servantProxyConfig = servantProxyConfig;
        this.url = url;
        this.dnsResolver = dnsResolver;
        init();
        connect();
    }

    public void init() {
        Charset charset = Charset.forName(servantProxyConfig.getCharsetName());
        TransportConfig transportConfig = TransportConfig.builder()
                .connectTimeoutMs(servantProxyConfig.getConnectTimeout())
                .tcpNoDelay(servantProxyConfig.isTcpNoDelay())
                .keepAlive(true)
                .charset(charset)
                .dnsResolver(dnsResolver)
                .build();

        if (logger.isLoggable(Level.INFO)) {
            NettyNativeTransportSelector.Transport transport = NettyTransportSupport.currentTransport();
            logger.log(Level.INFO, "[tars] client transport={0}", transport);
            if (transport == NettyNativeTransportSelector.Transport.NIO) {
                logger.log(Level.INFO, "[tars] fallback to NIO, {0}", NettyNativeTransportSelector.unavailableCause());
            }
        }

        bootstrap = NettyTransportSupport.createClientBootstrap(
                NettyTransportSupport.sharedClientEventLoopGroup(),
                transportConfig,
                new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        IdleStateHandler clientIdleHandler =
                                new IdleStateHandler(0, servantProxyConfig.getConnectTimeout(), 0, MILLISECONDS);
                        ChannelPipeline p = ch.pipeline();
                        p.addLast("flushConsolidation", new FlushConsolidationHandler(256, true))
                                .addLast("encoder", new TarsEncoder(charset))
                                .addLast("decoder", new TarsDecoder(charset))
                                .addLast("idle", clientIdleHandler)
                                .addLast("handler", new NettyClientHandler(
                                        NettyServantClient.this.channelHandler,
                                        servantProxyConfig,
                                        NettyServantClient.this));
                    }
                });
    }

    public NettyServantClient connect() {
        synchronized (connectLock) {
            if (isClosed.get()) {
                throw new RuntimeException("[tars] client is closed");
            }
            Channel newChannel;
            try {
                DnsResolver effectiveResolver = dnsResolver != null ? dnsResolver : NettyTransportSupport.defaultDnsResolver();
                newChannel = NettyTransportSupport.connect(
                        bootstrap,
                        url.getHost(),
                        url.getPort(),
                        servantProxyConfig.getConnectTimeout(),
                        effectiveResolver);
            } catch (IOException e) {
                throw new RuntimeException("[tars] cannot connect server " + url.getHost() + ":" + url.getPort(), e);
            }

            try {
                final Channel oldChannel = NettyServantClient.this.channel;
                if (oldChannel != null) {
                    try {
                        if (logger.isLoggable(Level.INFO)) {
                            logger.info("[Tars] reconnect new channel");
                        }
                        oldChannel.close();
                    } finally {
                        NettyClientHandler.removeBrokenChannel(oldChannel);
                    }
                }
            } finally {
                if (NettyServantClient.this.isClosed.get()) {
                    try {
                        if (logger.isLoggable(Level.INFO)) {
                            logger.info("[tars] close channel");
                        }
                        newChannel.close();
                    } finally {
                        NettyServantClient.this.channel = null;
                        NettyClientHandler.removeBrokenChannel(newChannel);
                    }
                } else {
                    NettyServantClient.this.channel = newChannel;
                }
            }
            return this;
        }
    }

    @Override
    public boolean isConnected() {
        Channel ch = getChannel();
        return ch != null && !isClosed.get() && ch.isActive();
    }

    public void reConnect() throws IOException {
        if (isClosed.get()) {
            throw new IOException("[Tars] client is closed");
        }
        Channel ch = this.channel;
        if (ch == null || !ch.isActive()) {
            connect();
        }
    }

    void handleReconnectNotice() {
        if (isClosed.get()) {
            return;
        }
        NettyTransportSupport.sharedClientEventLoopGroup().execute(() -> {
            if (!isClosed.get()) {
                try {
                    connect();
                } catch (Throwable t) {
                    logger.log(Level.WARNING, "[tars] reconnect after _reconnect_ notice failed", t);
                }
            }
        });
    }

    @Override
    public void setPushCallback(PushCallback callback) {
        this.pushCallback = callback;
        if (callback != null) {
            startAutoKeepAlive(this.keepAliveIntervalMs);
        } else {
            stopAutoKeepAlive();
        }
    }

    @Override
    public PushCallback getPushCallback() {
        return this.pushCallback;
    }

    @Override
    public void startAutoKeepAlive(long intervalMs) {
        if (isClosed.get()) {
            return;
        }
        long effectiveInterval = intervalMs > 0 ? intervalMs : Constants.DEFAULT_PUSH_KEEPALIVE_INTERVAL_MS;
        this.keepAliveIntervalMs = effectiveInterval;
        synchronized (keepAliveLock) {
            if (keepAliveFuture != null && !keepAliveFuture.isCancelled()) {
                keepAliveFuture.cancel(false);
            }
            if (isClosed.get()) {
                return;
            }
            keepAliveFuture = NettyTransportSupport.sharedClientEventLoopGroup().scheduleAtFixedRate(
                    this::doKeepAlive,
                    effectiveInterval,
                    effectiveInterval,
                    MILLISECONDS
            );
        }
    }

    @Override
    public void stopAutoKeepAlive() {
        synchronized (keepAliveLock) {
            if (keepAliveFuture != null) {
                keepAliveFuture.cancel(false);
                keepAliveFuture = null;
            }
        }
    }

    /**
     * Send a one-way {@code tars_ping} keep-alive frame on this connection.
     */
    public boolean doKeepAlive() {
        if (isClosed.get()) {
            return false;
        }
        Channel ch = this.channel;
        if (ch == null || !ch.isActive()) {
            return false;
        }
        TarsServantRequest pingReq = new TarsServantRequest();
        pingReq.setVersion(TarsHelper.VERSION);
        pingReq.setPacketType(TarsHelper.ONEWAY);
        pingReq.setMessageType(TarsHelper.MESSAGETYPENULL);
        pingReq.setServantName(servantProxyConfig.getSimpleObjectName() != null ? servantProxyConfig.getSimpleObjectName() : "");
        pingReq.setFunctionName(Constants.TARS_PING);
        pingReq.setData(EMPTY_BYTES);
        pingReq.setTimeout(servantProxyConfig.getSyncTimeout());
        pingReq.setContext(Collections.emptyMap());
        pingReq.setStatus(Collections.emptyMap());
        pingReq.setCharsetName(servantProxyConfig.getCharsetName());
        ch.writeAndFlush(pingReq, ch.voidPromise());
        return true;
    }

    @Override
    public void close() throws IOException {
        this.isClosed.set(true);
        stopAutoKeepAlive();
        Channel ch = this.channel;
        if (ch != null) {
            ch.close();
        }
    }

    @Override
    public Channel getChannel() {
        return this.channel;
    }

    public void ensureConnected() throws IOException {
        if (this.channel == null || !this.channel.isOpen() || !this.channel.isActive()) {
            throw new IOException("[Tars] channel is closed!" + this.channel);
        }
    }

    @Override
    public void sendOneWay(Request request) throws IOException {
        Channel ch = this.channel;
        if (ch == null || isClosed.get() || !ch.isActive()) {
            reConnect();
            ch = this.channel;
        }
        if (ch == null || !ch.isOpen() || !ch.isActive()) {
            throw new IOException("[Tars] channel is closed!" + ch);
        }
        ch.writeAndFlush(request, ch.voidPromise());
    }

    public CompletableFuture<Response> send(Request request) {
        Channel ch = this.channel;
        if (ch == null || isClosed.get() || !ch.isActive()) {
            try {
                reConnect();
            } catch (Throwable t) {
                CompletableFuture<Response> failed = new CompletableFuture<>();
                failed.completeExceptionally(t);
                return failed;
            }
            ch = this.channel;
            if (ch == null || !ch.isActive()) {
                CompletableFuture<Response> failed = new CompletableFuture<>();
                failed.completeExceptionally(new IOException("[Tars] channel is closed!" + ch));
                return failed;
            }
        }
        int reqTimeout = (request instanceof TarsServantRequest) ? ((TarsServantRequest) request).getTimeout() : 0;
        int timeout = reqTimeout > 0 ? reqTimeout : servantProxyConfig.getSyncTimeout();
        TicketFeature ticketFeature = TicketFeature.createFeature(ch, request, timeout);
        ch.writeAndFlush(request, ch.voidPromise());
        return ticketFeature;
    }
}
