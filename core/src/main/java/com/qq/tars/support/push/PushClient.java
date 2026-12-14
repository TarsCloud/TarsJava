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

import com.qq.tars.client.Communicator;
import com.qq.tars.client.push.PushCallback;
import com.qq.tars.client.push.PushCallbackDispatcher;
import com.qq.tars.client.util.ParseTools;
import com.qq.tars.common.support.Endpoint;
import com.qq.tars.common.util.Constants;
import com.qq.tars.protocol.util.TarsHelper;
import com.qq.tars.rpc.exc.ServerException;
import com.qq.tars.rpc.netty.TarsDecoder;
import com.qq.tars.rpc.netty.TarsEncoder;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.rpc.protocol.tars.TarsServantResponse;
import com.qq.tars.support.query.prx.EndpointF;
import com.qq.tars.transport.DnsResolver;
import com.qq.tars.transport.TransportConfig;
import com.qq.tars.transport.TransportEndpoint;
import com.qq.tars.transport.netty.NettyTransportSupport;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.*;
import io.netty.channel.socket.SocketChannel;
import io.netty.util.concurrent.ScheduledFuture;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Client-side push wrapper with asynchronous {@link PushCallback} dispatch, dynamic DNS resolution,
 * Tars object-string endpoint parsing, multi-endpoint failover, and optional auto-keepalive
 * (aligned with TarsRust {@code PushClient}, TarsGo {@code push.Client}, and TarsCpp push callbacks).
 */
public class PushClient implements AutoCloseable {
    private static final Logger logger = Logger.getLogger(PushClient.class.getName());

    private final List<TransportEndpoint> endpoints;
    private final PushCallback callback;
    private final Bootstrap bootstrap;
    private final AtomicInteger nextReqId = new AtomicInteger(1);
    private final AtomicInteger endpointCursor = new AtomicInteger(0);
    private final ConcurrentHashMap<Integer, CompletableFuture<TarsServantResponse>> pending = new ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final Object connectLock = new Object();
    private final Object keepAliveLock = new Object();

    private volatile String servantName;
    private volatile DnsResolver dnsResolver;
    private volatile long timeoutMs = 3000L;
    private volatile Channel channel;
    private volatile ScheduledFuture<?> keepAliveFuture;
    private volatile Runnable reconnectListener;

    public PushClient(String host, int port, PushCallback callback) {
        this("", Collections.singletonList(TransportEndpoint.ofTcp(host, port)), callback, null);
    }

    /**
     * Create a {@link PushClient} from either a {@code host:port} / {@code [ipv6]:port} address
     * or a full Tars object string (e.g., {@code "App.Server.Obj@tcp -h 127.0.0.1 -p 10015 -t 60000"}).
     */
    public PushClient(String addressOrObjectName, PushCallback callback) {
        Objects.requireNonNull(addressOrObjectName, "addressOrObjectName");
        this.callback = Objects.requireNonNull(callback, "callback");
        ParsedTarget parsed = parseTarget(addressOrObjectName);
        this.servantName = parsed.servantName;
        this.endpoints = parsed.endpoints;
        if (parsed.timeoutMs > 0) {
            this.timeoutMs = parsed.timeoutMs;
        }
        this.dnsResolver = null;
        this.bootstrap = buildBootstrap();
    }

    public PushClient(InetSocketAddress remoteAddress, PushCallback callback) {
        this("", Collections.singletonList(TransportEndpoint.ofTcp(
                Objects.requireNonNull(remoteAddress, "remoteAddress").getHostString(),
                remoteAddress.getPort())), callback, null);
    }

    public PushClient(
            String servantName,
            List<TransportEndpoint> endpoints,
            PushCallback callback,
            DnsResolver dnsResolver) {
        Objects.requireNonNull(endpoints, "endpoints");
        if (endpoints.isEmpty()) {
            throw new IllegalArgumentException("endpoints must not be empty");
        }
        this.servantName = servantName != null ? servantName : "";
        this.endpoints = Collections.unmodifiableList(new ArrayList<>(endpoints));
        this.callback = Objects.requireNonNull(callback, "callback");
        this.dnsResolver = dnsResolver;
        this.bootstrap = buildBootstrap();
    }

    /**
     * Create a {@link PushClient} backed by a {@link Communicator} and Tars object name
     * (aligned with TarsGo {@code push.NewClient} + {@code comm.StringToProxy(obj, client)}).
     *
     * <p>Accepts either direct endpoints ({@code "App.Server.Obj@tcp -h ... -p ..."}) or a registry-backed
     * servant name resolved via {@link Communicator#getEndpoint4All(String)}.
     */
    public static PushClient create(Communicator communicator, String objName, PushCallback callback) {
        Objects.requireNonNull(objName, "objName");
        Objects.requireNonNull(callback, "callback");
        if (ParseTools.hasServerNode(objName)) {
            return new PushClient(objName, callback);
        }
        Objects.requireNonNull(communicator, "communicator");
        List<EndpointF> registryEndpoints = communicator.getEndpoint4All(objName);
        if (registryEndpoints == null || registryEndpoints.isEmpty()) {
            throw new IllegalStateException("No active endpoints resolved for push servant: " + objName);
        }
        List<TransportEndpoint> targets = new ArrayList<>(registryEndpoints.size());
        long resolvedTimeout = 0L;
        for (EndpointF ep : registryEndpoints) {
            if (ep != null && ep.host != null && !ep.host.isEmpty() && ep.port > 0) {
                int timeout = ep.timeout > 0 ? ep.timeout : 3000;
                if (resolvedTimeout == 0L && ep.timeout > 0) {
                    resolvedTimeout = ep.timeout;
                }
                targets.add(new TransportEndpoint(ep.istcp == 0 ? "udp" : "tcp", ep.host, ep.port, timeout));
            }
        }
        if (targets.isEmpty()) {
            throw new IllegalStateException("No valid endpoints resolved for push servant: " + objName);
        }
        PushClient client = new PushClient(objName, targets, callback, null);
        if (resolvedTimeout > 0) {
            client.setTimeout(resolvedTimeout);
        }
        return client;
    }

    private Bootstrap buildBootstrap() {
        TransportConfig transportConfig = TransportConfig.builder()
                .connectTimeoutMs((int) Math.min(timeoutMs, Integer.MAX_VALUE))
                .tcpNoDelay(true)
                .keepAlive(true)
                .charset(StandardCharsets.UTF_8)
                .dnsResolver(dnsResolver)
                .build();
        PushClientChannelHandler handler = new PushClientChannelHandler();
        return NettyTransportSupport.createClientBootstrap(
                NettyTransportSupport.sharedClientEventLoopGroup(),
                transportConfig,
                new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        ch.pipeline()
                                .addLast("encoder", new TarsEncoder(StandardCharsets.UTF_8))
                                .addLast("decoder", new TarsDecoder(StandardCharsets.UTF_8, false, true))
                                .addLast("handler", handler);
                    }
                });
    }

    /**
     * Configure the {@code sServantName} sent in outgoing {@code RequestPacket} frames.
     */
    public PushClient setServantName(String servantName) {
        this.servantName = servantName != null ? servantName : "";
        return this;
    }

    /**
     * Return the configured {@code sServantName} sent in outgoing {@code RequestPacket} frames.
     */
    public String getServantName() {
        return servantName;
    }

    /**
     * Return the immutable list of configured target endpoints.
     */
    public List<TransportEndpoint> getEndpoints() {
        return endpoints;
    }

    /**
     * Configure a custom {@link DnsResolver} for this client ({@code null} uses {@link NettyTransportSupport#defaultDnsResolver()}).
     */
    public PushClient setDnsResolver(DnsResolver dnsResolver) {
        this.dnsResolver = dnsResolver;
        return this;
    }

    public DnsResolver getDnsResolver() {
        return dnsResolver;
    }

    /**
     * Configure request and connect timeout in milliseconds.
     */
    public PushClient setTimeout(long timeoutMs) {
        if (timeoutMs > 0) {
            this.timeoutMs = timeoutMs;
        }
        return this;
    }

    /**
     * Current request/connect timeout in milliseconds.
     */
    public long getTimeout() {
        return timeoutMs;
    }

    /**
     * Optional listener notified when a {@code _reconnect_} notice arrives from the server.
     */
    public PushClient setReconnectListener(Runnable listener) {
        this.reconnectListener = listener;
        return this;
    }

    /**
     * Connect to the push server with an initial handshake payload ({@code sFuncName = "push"}).
     */
    public byte[] connect(byte[] req) throws IOException, TimeoutException {
        return request(Constants.TARS_PUSH_FUNC, req);
    }

    /**
     * Asynchronously connect to the push server with an initial handshake payload ({@code sFuncName = "push"}).
     */
    public CompletableFuture<byte[]> connectAsync(byte[] req) {
        return requestAsync(Constants.TARS_PUSH_FUNC, req);
    }

    /**
     * Send a named request over the push connection and await its reply synchronously.
     */
    public byte[] request(String funcName, byte[] payload) throws IOException, TimeoutException {
        CompletableFuture<byte[]> future = requestAsync(funcName, payload);
        long timeout = this.timeoutMs;
        try {
            return future.get(timeout, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(false);
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted waiting for push response", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException) {
                throw (IOException) cause;
            }
            if (cause instanceof TimeoutException) {
                throw (TimeoutException) cause;
            }
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            throw new IOException("Push request failed: " + (cause != null ? cause.getMessage() : e.getMessage()), cause);
        }
    }

    /**
     * Send a named request over the push connection asynchronously.
     */
    public CompletableFuture<byte[]> requestAsync(String funcName, byte[] payload) {
        if (closed.get()) {
            return CompletableFuture.failedFuture(new IOException("PushClient is closed"));
        }

        Channel ch;
        try {
            ch = ensureConnected();
        } catch (IOException e) {
            return CompletableFuture.failedFuture(e);
        }

        long timeout = this.timeoutMs;
        int reqId = genReqId();
        TarsServantRequest pkt = new TarsServantRequest(reqId);
        pkt.setVersion(TarsHelper.VERSION);
        pkt.setPacketType(TarsHelper.NORMAL);
        pkt.setMessageType(TarsHelper.MESSAGETYPENULL);
        pkt.setServantName(this.servantName);
        pkt.setFunctionName(Objects.requireNonNull(funcName, "funcName"));
        pkt.setData(payload != null ? payload : new byte[0]);
        pkt.setTimeout((int) Math.min(timeout, Integer.MAX_VALUE));
        pkt.setContext(Collections.emptyMap());
        pkt.setStatus(Collections.emptyMap());
        pkt.setCharsetName(StandardCharsets.UTF_8.name());

        CompletableFuture<TarsServantResponse> rawFuture = new CompletableFuture<>();
        pending.put(reqId, rawFuture);

        ScheduledFuture<?> timeoutTask = ch.eventLoop().schedule(() -> {
            CompletableFuture<TarsServantResponse> removed = pending.remove(reqId);
            if (removed != null) {
                removed.completeExceptionally(new TimeoutException("Push request timed out after " + timeout + "ms"));
            }
        }, timeout, TimeUnit.MILLISECONDS);

        rawFuture.whenComplete((r, ex) -> timeoutTask.cancel(false));

        ch.writeAndFlush(pkt).addListener((ChannelFutureListener) wf -> {
            if (!wf.isSuccess()) {
                CompletableFuture<TarsServantResponse> removed = pending.remove(reqId);
                if (removed != null) {
                    removed.completeExceptionally(wf.cause() != null ? wf.cause() : new IOException("Write failed"));
                }
            }
        });

        return rawFuture.thenApply(rsp -> {
            if (rsp.getRet() == TarsHelper.SERVERSUCCESS) {
                return rsp.getData() != null ? rsp.getData() : new byte[0];
            }
            throw ServerException.makeException(rsp.getRet(), rsp.getRemark());
        });
    }

    /**
     * Send a single {@code tars_ping} keep-alive probe and wait for the server reply.
     */
    public void ping() throws IOException, TimeoutException {
        request(Constants.TARS_PING, new byte[0]);
    }

    /**
     * Asynchronously send a {@code tars_ping} keep-alive probe.
     */
    public CompletableFuture<Void> pingAsync() {
        return requestAsync(Constants.TARS_PING, new byte[0]).thenAccept(ignored -> {
        });
    }

    /**
     * Start a background periodic task sending {@code tars_ping} every {@code intervalMs} milliseconds until {@link #close()}.
     */
    public void startAutoKeepAlive(long intervalMs) {
        if (closed.get()) {
            return;
        }
        long effectiveInterval = Math.max(intervalMs, 20L);
        synchronized (keepAliveLock) {
            stopAutoKeepAlive();
            if (closed.get()) {
                return;
            }
            keepAliveFuture = NettyTransportSupport.sharedClientEventLoopGroup().scheduleAtFixedRate(() -> {
                if (closed.get()) {
                    return;
                }
                pingAsync().exceptionally(ex -> {
                    logger.log(Level.FINE, "[tars] PushClient keepalive ping failed", ex);
                    return null;
                });
            }, effectiveInterval, effectiveInterval, TimeUnit.MILLISECONDS);
        }
    }

    /**
     * Stop the periodic auto-keepalive task if running.
     */
    public void stopAutoKeepAlive() {
        synchronized (keepAliveLock) {
            if (keepAliveFuture != null) {
                keepAliveFuture.cancel(false);
                keepAliveFuture = null;
            }
        }
    }

    /**
     * Whether the underlying transport connection is currently open and active.
     */
    public boolean isConnected() {
        Channel ch = this.channel;
        return !closed.get() && ch != null && ch.isActive();
    }

    /**
     * Whether this client has been closed.
     */
    public boolean isClosed() {
        return closed.get();
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        stopAutoKeepAlive();
        failAllPending(new IOException("PushClient closed"));
        Channel ch = this.channel;
        this.channel = null;
        if (ch != null) {
            ch.close().syncUninterruptibly();
        }
    }

    private Channel ensureConnected() throws IOException {
        Channel ch = this.channel;
        if (ch != null && ch.isActive()) {
            return ch;
        }
        synchronized (connectLock) {
            if (closed.get()) {
                throw new IOException("PushClient is closed");
            }
            ch = this.channel;
            if (ch != null && ch.isActive()) {
                return ch;
            }
            DnsResolver effectiveResolver = dnsResolver != null ? dnsResolver : NettyTransportSupport.defaultDnsResolver();
            int timeout = (int) Math.min(this.timeoutMs, Integer.MAX_VALUE);
            int total = endpoints.size();
            int startIdx = (endpointCursor.getAndIncrement() & Integer.MAX_VALUE) % total;
            IOException lastException = null;
            for (int i = 0; i < total; i++) {
                TransportEndpoint ep = endpoints.get((startIdx + i) % total);
                try {
                    Channel newChannel = NettyTransportSupport.connect(
                            bootstrap,
                            ep.getHost(),
                            ep.getPort(),
                            timeout,
                            effectiveResolver);
                    if (closed.get()) {
                        newChannel.close();
                        throw new IOException("PushClient closed during connect");
                    }
                    this.channel = newChannel;
                    return newChannel;
                } catch (IOException e) {
                    lastException = e;
                }
            }
            throw lastException != null
                    ? lastException
                    : new IOException("Failed to connect to push endpoints: " + endpoints);
        }
    }

    private int genReqId() {
        while (true) {
            int cur = nextReqId.get();
            int next = (cur >= Integer.MAX_VALUE - 1 || cur < 0) ? 1 : cur + 1;
            if (nextReqId.compareAndSet(cur, next) && next != 0) {
                return next;
            }
        }
    }

    private void failAllPending(Throwable cause) {
        for (Integer key : pending.keySet()) {
            CompletableFuture<TarsServantResponse> f = pending.remove(key);
            if (f != null) {
                f.completeExceptionally(cause);
            }
        }
    }

    private static final class ParsedTarget {
        final String servantName;
        final List<TransportEndpoint> endpoints;
        final long timeoutMs;

        ParsedTarget(String servantName, List<TransportEndpoint> endpoints, long timeoutMs) {
            this.servantName = servantName;
            this.endpoints = endpoints;
            this.timeoutMs = timeoutMs;
        }
    }

    private static ParsedTarget parseTarget(String target) {
        String trimmed = target.trim();
        if (ParseTools.hasServerNode(trimmed)) {
            int at = trimmed.indexOf(Constants.TARS_AT);
            String servant = trimmed.substring(0, at).trim();
            String endpointList = trimmed.substring(at + 1).trim();
            List<String> parts = ParseTools.splitEndpoints(endpointList);
            if (parts.isEmpty()) {
                throw new IllegalArgumentException("No endpoints found in Tars object string: " + target);
            }
            List<TransportEndpoint> parsedEndpoints = new ArrayList<>(parts.size());
            long parsedTimeout = 0L;
            for (String part : parts) {
                Endpoint ep = Endpoint.parseString(part);
                if (parsedTimeout == 0L && ep.timeout() > 0) {
                    parsedTimeout = ep.timeout();
                }
                parsedEndpoints.add(TransportEndpoint.fromEndpoint(ep));
            }
            return new ParsedTarget(servant, Collections.unmodifiableList(parsedEndpoints), parsedTimeout);
        }
        return new ParsedTarget("", Collections.singletonList(TransportEndpoint.parseHostPort(trimmed)), 0L);
    }

    @ChannelHandler.Sharable
    private final class PushClientChannelHandler extends SimpleChannelInboundHandler<TarsServantResponse> {

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, TarsServantResponse response) {
            if (response.getRequestId() == 0) {
                if (response.isReconnectMessage()) {
                    logger.fine("[tars] PushClient received _reconnect_ notice from server");
                    PushCallbackDispatcher.dispatchReconnect(callback);
                    Runnable listener = reconnectListener;
                    if (listener != null) {
                        PushCallbackDispatcher.execute(listener);
                    }
                    return;
                }
                PushCallbackDispatcher.dispatch(callback, response.getData());
                return;
            }

            CompletableFuture<TarsServantResponse> future = pending.remove(response.getRequestId());
            if (future != null) {
                future.complete(response);
            }
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) throws Exception {
            String remote = ctx.channel().remoteAddress() != null
                    ? ctx.channel().remoteAddress().toString()
                    : endpoints.toString();
            failAllPending(new IOException("Push connection closed: " + remote));
            PushCallbackDispatcher.dispatchClose(callback, remote);
            super.channelInactive(ctx);
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            logger.log(Level.FINE, "[tars] PushClient channel exception", cause);
            failAllPending(cause);
            ctx.close();
        }
    }
}
