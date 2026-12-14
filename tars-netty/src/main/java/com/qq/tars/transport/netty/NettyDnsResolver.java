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
import io.netty.channel.ChannelFactory;
import io.netty.channel.EventLoop;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.epoll.EpollDatagramChannel;
import io.netty.channel.kqueue.KQueueDatagramChannel;
import io.netty.channel.socket.DatagramChannel;
import io.netty.channel.socket.nio.NioDatagramChannel;
import io.netty.resolver.AddressResolverGroup;
import io.netty.resolver.HostsFileEntriesResolver;
import io.netty.resolver.dns.DnsNameResolver;
import io.netty.resolver.dns.DnsNameResolverBuilder;
import io.netty.util.concurrent.Future;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Netty-backed asynchronous DNS resolver with TTL caching, native datagram transport selection
 * (Epoll/KQueue/NIO), {@code /etc/hosts} support, and automatic JDK fallback.
 */
public class NettyDnsResolver implements DnsResolver, AutoCloseable {
    private static final Logger logger = Logger.getLogger(NettyDnsResolver.class.getName());
    public static final long DEFAULT_QUERY_TIMEOUT_MS = 3_000L;

    private final EventLoopGroup ownedEventLoopGroup;
    private final DnsNameResolver nettyResolver;
    private final CachingDnsResolver cachingResolver;
    private final long queryTimeoutMs;

    public NettyDnsResolver() {
        this(
                CachingDnsResolver.DEFAULT_POSITIVE_TTL_MS,
                CachingDnsResolver.DEFAULT_NEGATIVE_TTL_MS,
                DEFAULT_QUERY_TIMEOUT_MS
        );
    }

    public NettyDnsResolver(long positiveTtlMs, long negativeTtlMs, long queryTimeoutMs) {
        this.queryTimeoutMs = queryTimeoutMs > 0 ? queryTimeoutMs : DEFAULT_QUERY_TIMEOUT_MS;
        this.ownedEventLoopGroup = NettyTransportSupport.newEventLoopGroup(1, "tars-dns-resolver");
        this.nettyResolver = createNettyResolver(this.ownedEventLoopGroup.next(), this.queryTimeoutMs);
        this.cachingResolver = new CachingDnsResolver(this::lookupInternal, positiveTtlMs, negativeTtlMs);
    }

    public NettyDnsResolver(EventLoop eventLoop, long positiveTtlMs, long negativeTtlMs, long queryTimeoutMs) {
        this.queryTimeoutMs = queryTimeoutMs > 0 ? queryTimeoutMs : DEFAULT_QUERY_TIMEOUT_MS;
        this.ownedEventLoopGroup = null;
        this.nettyResolver = createNettyResolver(eventLoop, this.queryTimeoutMs);
        this.cachingResolver = new CachingDnsResolver(this::lookupInternal, positiveTtlMs, negativeTtlMs);
    }

    private static DnsNameResolver createNettyResolver(EventLoop eventLoop, long queryTimeoutMs) {
        try {
            return new DnsNameResolverBuilder(eventLoop)
                    .channelFactory(selectDatagramChannelFactory())
                    .hostsFileEntriesResolver(HostsFileEntriesResolver.DEFAULT)
                    .queryTimeoutMillis(queryTimeoutMs)
                    .build();
        } catch (Throwable t) {
            logger.log(Level.WARNING, "[tars] Failed to initialize Netty DnsNameResolver; using JDK fallback", t);
            return null;
        }
    }

    private static ChannelFactory<? extends DatagramChannel> selectDatagramChannelFactory() {
        NettyNativeTransportSelector.Transport transport = NettyNativeTransportSelector.current();
        switch (transport) {
            case EPOLL:
                return EpollDatagramChannel::new;
            case KQUEUE:
                return KQueueDatagramChannel::new;
            default:
                return NioDatagramChannel::new;
        }
    }

    private List<InetAddress> lookupInternal(String normalizedHost) throws UnknownHostException {
        if (nettyResolver != null) {
            try {
                Future<List<InetAddress>> future = nettyResolver.resolveAll(normalizedHost);
                if (future.awaitUninterruptibly(queryTimeoutMs, TimeUnit.MILLISECONDS) && future.isSuccess()) {
                    List<InetAddress> addrs = future.getNow();
                    if (addrs != null && !addrs.isEmpty()) {
                        return addrs;
                    }
                }
            } catch (Throwable t) {
                logger.log(Level.FINE, "[tars] Netty DNS lookup fell back to system resolver for " + normalizedHost, t);
            }
        }
        return CachingDnsResolver.systemLookup(normalizedHost);
    }

    @Override
    public List<InetAddress> resolveAll(String host) throws UnknownHostException {
        return cachingResolver.resolveAll(host);
    }

    /**
     * Resolve the next socket address in round-robin order for multi-IP hostnames.
     */
    public InetSocketAddress resolveNext(String host, int port) throws UnknownHostException {
        return cachingResolver.resolveNext(host, port);
    }

    @Override
    public CompletableFuture<List<InetAddress>> resolveAllAsync(String host) {
        String normalized = DnsResolver.normalizeHost(host);
        if (DnsResolver.isIpLiteral(normalized)) {
            try {
                return CompletableFuture.completedFuture(cachingResolver.resolveAll(normalized));
            } catch (UnknownHostException e) {
                return CompletableFuture.failedFuture(e);
            }
        }
        return DnsResolver.super.resolveAllAsync(host);
    }

    @Override
    public void invalidate(String host) {
        cachingResolver.invalidate(host);
        if (nettyResolver != null) {
            nettyResolver.resolveCache().clear(DnsResolver.normalizeHost(host));
        }
    }

    @Override
    public void invalidateAll() {
        cachingResolver.invalidateAll();
        if (nettyResolver != null) {
            nettyResolver.resolveCache().clear();
        }
    }

    /**
     * Adapt this resolver to a Netty {@link AddressResolverGroup} for direct use with {@code Bootstrap.resolver(...)}.
     */
    public AddressResolverGroup<InetSocketAddress> toNettyResolverGroup() {
        return NettyTransportSupport.toNettyResolverGroup(this);
    }

    @Override
    public void close() {
        if (nettyResolver != null) {
            try {
                nettyResolver.close();
            } catch (Throwable ignored) {
            }
        }
        if (ownedEventLoopGroup != null) {
            NettyTransportSupport.shutdownGracefully(ownedEventLoopGroup);
        }
    }
}
