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
package com.qq.tars.transport.netty;

import com.qq.tars.rpc.netty.NettyNativeTransportSelector;
import com.qq.tars.transport.CachingDnsResolver;
import com.qq.tars.transport.DnsResolver;
import com.qq.tars.transport.TransportConfig;
import io.netty.bootstrap.Bootstrap;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.PooledByteBufAllocator;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.epoll.EpollEventLoopGroup;
import io.netty.channel.epoll.EpollServerSocketChannel;
import io.netty.channel.epoll.EpollSocketChannel;
import io.netty.channel.kqueue.KQueueEventLoopGroup;
import io.netty.channel.kqueue.KQueueServerSocketChannel;
import io.netty.channel.kqueue.KQueueSocketChannel;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.resolver.AbstractAddressResolver;
import io.netty.resolver.AddressResolver;
import io.netty.resolver.AddressResolverGroup;
import io.netty.resolver.NoopAddressResolverGroup;
import io.netty.util.concurrent.DefaultThreadFactory;
import io.netty.util.concurrent.EventExecutor;
import io.netty.util.concurrent.Promise;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Unified Netty transport &amp; DNS factory used by Tars RPC clients, servers, push clients, and push servers.
 *
 * <p>Centralizes native transport selection (Epoll / KQueue / NIO), {@link EventLoopGroup} lifecycle,
 * {@link Bootstrap} / {@link ServerBootstrap} construction, DNS resolution with multi-IP connection failover,
 * and graceful event-loop shutdown.
 */
public final class NettyTransportSupport {
    private static final Logger logger = Logger.getLogger(NettyTransportSupport.class.getName());
    private static final int DEFAULT_CLIENT_IO_THREADS = Math.min(Runtime.getRuntime().availableProcessors() + 8, 32);

    private static final class TransportHolder {
        static final NettyNativeTransportSelector.Transport INSTANCE = NettyNativeTransportSelector.current();
    }

    private static final class SharedClientGroupHolder {
        static final EventLoopGroup INSTANCE = newEventLoopGroup(DEFAULT_CLIENT_IO_THREADS, "tars-transport-client");
    }

    private static volatile DnsResolver customDefaultResolver;
    private static volatile DnsResolver builtinDefaultResolver;

    private NettyTransportSupport() {
    }

    public static NettyNativeTransportSelector.Transport currentTransport() {
        return TransportHolder.INSTANCE;
    }

    /**
     * Create a new daemon {@link EventLoopGroup} matching the active native transport (Epoll / KQueue / NIO).
     */
    public static EventLoopGroup newEventLoopGroup(int threads, String threadPrefix) {
        int nThreads = Math.max(1, threads);
        String prefix = (threadPrefix == null || threadPrefix.isEmpty()) ? "tars-transport" : threadPrefix;
        ThreadFactory threadFactory = new DefaultThreadFactory(prefix, true);
        switch (currentTransport()) {
            case EPOLL:
                return new EpollEventLoopGroup(nThreads, threadFactory);
            case KQUEUE:
                return new KQueueEventLoopGroup(nThreads, threadFactory);
            default:
                return new NioEventLoopGroup(nThreads, threadFactory);
        }
    }

    /**
     * Return the lazily initialized shared client-side {@link EventLoopGroup}.
     */
    public static EventLoopGroup sharedClientEventLoopGroup() {
        return SharedClientGroupHolder.INSTANCE;
    }

    private static boolean useJdkDnsInNativeImage() {
        return System.getProperty("org.graalvm.nativeimage.imagecode") != null
                && !Boolean.getBoolean(NettyNativeTransportSelector.FORCE_NATIVE_TRANSPORT_PROP);
    }

    /**
     * Return the process-wide default {@link DnsResolver}.
     * Defaults to JDK {@link CachingDnsResolver} in GraalVM Native Image to avoid native DNS JNI issues.
     */
    public static DnsResolver defaultDnsResolver() {
        DnsResolver custom = customDefaultResolver;
        if (custom != null) {
            return custom;
        }
        DnsResolver builtin = builtinDefaultResolver;
        if (builtin == null) {
            synchronized (NettyTransportSupport.class) {
                builtin = builtinDefaultResolver;
                if (builtin == null) {
                    builtin = useJdkDnsInNativeImage() ? new CachingDnsResolver() : new NettyDnsResolver();
                    builtinDefaultResolver = builtin;
                }
            }
        }
        return builtin;
    }

    /**
     * Override the process-wide default {@link DnsResolver} (passing {@code null} restores the built-in {@link NettyDnsResolver}).
     */
    public static void setDefaultDnsResolver(DnsResolver resolver) {
        customDefaultResolver = resolver;
    }

    /**
     * Return {@code config.getDnsResolver()} if configured, otherwise {@link #defaultDnsResolver()}.
     */
    public static DnsResolver effectiveDnsResolver(TransportConfig config) {
        if (config != null && config.getDnsResolver() != null) {
            return config.getDnsResolver();
        }
        return defaultDnsResolver();
    }

    /**
     * Create a configured client {@link Bootstrap} using the active native transport and pooled allocator.
     */
    public static Bootstrap createClientBootstrap(
            EventLoopGroup group,
            TransportConfig config,
            ChannelInitializer<SocketChannel> initializer) {
        Objects.requireNonNull(group, "group");
        Objects.requireNonNull(initializer, "initializer");
        TransportConfig cfg = config != null ? config : TransportConfig.defaults();

        Bootstrap bootstrap = new Bootstrap();
        bootstrap.group(group);
        NettyNativeTransportSelector.Transport transport = currentTransport();
        if (logger.isLoggable(Level.FINE)) {
            logger.log(Level.FINE, "[tars] client transport={0}", transport);
            if (transport == NettyNativeTransportSelector.Transport.NIO) {
                logger.log(Level.FINE, "[tars] fallback to NIO, {0}", NettyNativeTransportSelector.unavailableCause());
            }
        }
        switch (transport) {
            case EPOLL:
                bootstrap.channelFactory(EpollSocketChannel::new);
                break;
            case KQUEUE:
                bootstrap.channelFactory(KQueueSocketChannel::new);
                break;
            default:
                bootstrap.channelFactory(NioSocketChannel::new);
                break;
        }
        bootstrap.resolver(NoopAddressResolverGroup.INSTANCE);
        bootstrap.option(ChannelOption.SO_KEEPALIVE, cfg.isKeepAlive())
                .option(ChannelOption.TCP_NODELAY, cfg.isTcpNoDelay())
                .option(ChannelOption.ALLOCATOR, PooledByteBufAllocator.DEFAULT)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, cfg.getConnectTimeoutMs())
                .handler(initializer);
        return bootstrap;
    }

    /**
     * Create a configured {@link ServerBootstrap} using the active native transport and pooled allocator.
     */
    public static ServerBootstrap createServerBootstrap(
            EventLoopGroup bossGroup,
            EventLoopGroup workerGroup,
            TransportConfig config,
            ChannelInitializer<SocketChannel> childInitializer) {
        Objects.requireNonNull(bossGroup, "bossGroup");
        Objects.requireNonNull(workerGroup, "workerGroup");
        Objects.requireNonNull(childInitializer, "childInitializer");
        TransportConfig cfg = config != null ? config : TransportConfig.defaults();

        ServerBootstrap bootstrap = new ServerBootstrap();
        switch (currentTransport()) {
            case EPOLL:
                bootstrap.channelFactory(EpollServerSocketChannel::new);
                break;
            case KQUEUE:
                bootstrap.channelFactory(KQueueServerSocketChannel::new);
                break;
            default:
                bootstrap.channelFactory(NioServerSocketChannel::new);
                break;
        }
        bootstrap.group(bossGroup, workerGroup)
                .option(ChannelOption.SO_REUSEADDR, cfg.isReuseAddress())
                .childOption(ChannelOption.TCP_NODELAY, cfg.isTcpNoDelay())
                .childOption(ChannelOption.SO_KEEPALIVE, cfg.isKeepAlive())
                .childOption(ChannelOption.ALLOCATOR, PooledByteBufAllocator.DEFAULT)
                .childHandler(childInitializer);
        return bootstrap;
    }

    /**
     * Resolve {@code host} via {@code resolver} and establish a TCP connection, automatically failing over
     * across all resolved IP addresses if an address is unreachable.
     */
    public static Channel connect(
            Bootstrap bootstrap,
            String host,
            int port,
            int connectTimeoutMs,
            DnsResolver resolver) throws IOException {
        Objects.requireNonNull(bootstrap, "bootstrap");
        DnsResolver effectiveResolver = resolver != null ? resolver : defaultDnsResolver();
        int effectiveTimeoutMs = connectTimeoutMs > 0 ? connectTimeoutMs : 3000;

        List<InetSocketAddress> candidates;
        try {
            candidates = effectiveResolver.resolveAll(host, port);
        } catch (UnknownHostException e) {
            throw new IOException("[tars] DNS resolution failed for host: " + host, e);
        }
        if (candidates == null || candidates.isEmpty()) {
            throw new IOException("[tars] DNS returned no addresses for host: " + host);
        }

        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(effectiveTimeoutMs);
        Throwable lastCause = null;
        InetSocketAddress lastTarget = null;
        boolean timedOut = false;

        for (int i = 0; i < candidates.size(); i++) {
            InetSocketAddress target = candidates.get(i);
            lastTarget = target;
            long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime());
            if (remainingMs <= 0) {
                timedOut = true;
                break;
            }
            int remainingAttempts = candidates.size() - i;
            int attemptTimeoutMs = (remainingAttempts > 1)
                    ? (int) Math.max(100L, Math.min(remainingMs, Math.max(remainingMs / remainingAttempts, 500L)))
                    : (int) Math.min(remainingMs, Integer.MAX_VALUE);

            bootstrap.option(ChannelOption.CONNECT_TIMEOUT_MILLIS, attemptTimeoutMs);
            ChannelFuture cf = bootstrap.connect(target);
            boolean completed = cf.awaitUninterruptibly(attemptTimeoutMs, TimeUnit.MILLISECONDS);
            if (completed && cf.isSuccess()) {
                return cf.channel();
            }
            if (!completed) {
                timedOut = true;
                cf.cancel(true);
                Channel ch = cf.channel();
                if (ch != null) {
                    ch.close();
                }
            } else {
                lastCause = cf.cause();
            }
        }

        if (!DnsResolver.isIpLiteral(host)) {
            effectiveResolver.invalidate(host);
        }
        if (lastCause != null) {
            throw new IOException("[tars] failed to connect to " + host + ":" + port + " (last target=" + lastTarget + ")", lastCause);
        }
        if (timedOut) {
            throw new IOException("[tars] connect timeout (" + effectiveTimeoutMs + "ms) to " + host + ":" + port);
        }
        throw new IOException("[tars] failed to connect to " + host + ":" + port);
    }

    /**
     * Resolve a local bind address using {@code resolver}, handling wildcard {@code *} / {@code 0.0.0.0} / empty hosts.
     */
    public static InetSocketAddress resolveBindAddress(String host, int port, DnsResolver resolver) throws IOException {
        if (host == null || host.trim().isEmpty() || "*".equals(host.trim())) {
            return new InetSocketAddress(port);
        }
        DnsResolver effectiveResolver = resolver != null ? resolver : defaultDnsResolver();
        try {
            return effectiveResolver.resolve(host, port);
        } catch (UnknownHostException e) {
            throw new IOException("[tars] failed to resolve bind host: " + host, e);
        }
    }

    /**
     * Gracefully shut down an {@link EventLoopGroup} with zero quiet period so tests and servers exit promptly.
     */
    public static void shutdownGracefully(EventLoopGroup group) {
        if (group != null && !group.isShuttingDown() && !group.isShutdown()) {
            group.shutdownGracefully(0, 2000, TimeUnit.MILLISECONDS).syncUninterruptibly();
        }
    }

    /**
     * Bridge any {@link DnsResolver} into a Netty {@link AddressResolverGroup}.
     */
    public static AddressResolverGroup<InetSocketAddress> toNettyResolverGroup(final DnsResolver resolver) {
        Objects.requireNonNull(resolver, "resolver");
        return new AddressResolverGroup<InetSocketAddress>() {
            @Override
            protected AddressResolver<InetSocketAddress> newResolver(EventExecutor executor) {
                return new AbstractAddressResolver<InetSocketAddress>(executor) {
                    @Override
                    protected boolean doIsResolved(InetSocketAddress address) {
                        return !address.isUnresolved();
                    }

                    @Override
                    protected void doResolve(InetSocketAddress unresolvedAddress, Promise<InetSocketAddress> promise) {
                        try {
                            InetSocketAddress resolved = resolver.resolve(
                                    unresolvedAddress.getHostString(),
                                    unresolvedAddress.getPort());
                            promise.setSuccess(resolved);
                        } catch (Throwable t) {
                            promise.setFailure(t);
                        }
                    }

                    @Override
                    protected void doResolveAll(InetSocketAddress unresolvedAddress, Promise<List<InetSocketAddress>> promise) {
                        try {
                            List<InetSocketAddress> resolved = resolver.resolveAll(
                                    unresolvedAddress.getHostString(),
                                    unresolvedAddress.getPort());
                            promise.setSuccess(resolved);
                        } catch (Throwable t) {
                            promise.setFailure(t);
                        }
                    }
                };
            }
        };
    }
}
