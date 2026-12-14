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

import com.qq.tars.transport.DnsResolver;
import com.qq.tars.transport.TransportClient;
import com.qq.tars.transport.TransportConfig;
import com.qq.tars.transport.TransportEndpoint;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.socket.SocketChannel;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Reusable Netty implementation of {@link TransportClient} integrating dynamic {@link DnsResolver}
 * lookup (with multi-IP failover) and thread-safe connection lifecycle management.
 */
public class NettyTransportClient implements TransportClient {

    private final TransportEndpoint endpoint;
    private final TransportConfig config;
    private final EventLoopGroup eventLoopGroup;
    private final boolean ownsEventLoopGroup;
    private final Bootstrap bootstrap;
    private final Object connectLock = new Object();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private volatile Channel channel;

    public NettyTransportClient(
            TransportEndpoint endpoint,
            TransportConfig config,
            ChannelInitializer<SocketChannel> initializer) {
        this(endpoint, config, NettyTransportSupport.sharedClientEventLoopGroup(), false, initializer);
    }

    public NettyTransportClient(
            TransportEndpoint endpoint,
            TransportConfig config,
            EventLoopGroup eventLoopGroup,
            boolean ownsEventLoopGroup,
            ChannelInitializer<SocketChannel> initializer) {
        this.endpoint = Objects.requireNonNull(endpoint, "endpoint");
        this.config = config != null ? config : TransportConfig.defaults();
        this.eventLoopGroup = Objects.requireNonNull(eventLoopGroup, "eventLoopGroup");
        this.ownsEventLoopGroup = ownsEventLoopGroup;
        this.bootstrap = NettyTransportSupport.createClientBootstrap(this.eventLoopGroup, this.config, initializer);
    }

    @Override
    public TransportEndpoint getEndpoint() {
        return endpoint;
    }

    public TransportConfig getConfig() {
        return config;
    }

    public EventLoopGroup getEventLoopGroup() {
        return eventLoopGroup;
    }

    @Override
    public void connect() throws IOException {
        connect(config.getConnectTimeoutMs());
    }

    public void connect(int timeoutMs) throws IOException {
        synchronized (connectLock) {
            if (closed.get()) {
                throw new IOException("[tars] transport client is closed: " + endpoint);
            }
            DnsResolver resolver = NettyTransportSupport.effectiveDnsResolver(config);
            int effectiveTimeout = timeoutMs > 0 ? timeoutMs : config.getConnectTimeoutMs();
            Channel newChannel = NettyTransportSupport.connect(
                    bootstrap,
                    endpoint.getHost(),
                    endpoint.getPort(),
                    effectiveTimeout,
                    resolver);
            Channel oldChannel = this.channel;
            if (closed.get()) {
                newChannel.close();
                throw new IOException("[tars] transport client closed during connect: " + endpoint);
            }
            this.channel = newChannel;
            if (oldChannel != null && oldChannel != newChannel) {
                oldChannel.close();
            }
        }
    }

    @Override
    public void reconnect() throws IOException {
        if (closed.get()) {
            throw new IOException("[tars] transport client is closed: " + endpoint);
        }
        Channel ch = this.channel;
        if (ch == null || !ch.isActive()) {
            connect();
        }
    }

    @Override
    public boolean isConnected() {
        Channel ch = this.channel;
        return !closed.get() && ch != null && ch.isActive();
    }

    @Override
    public boolean isClosed() {
        return closed.get();
    }

    @Override
    public Channel getChannel() {
        return this.channel;
    }

    @Override
    public ChannelFuture writeAndFlush(Object message) throws IOException {
        if (!isConnected()) {
            reconnect();
        }
        Channel ch = this.channel;
        if (ch == null || !ch.isActive()) {
            throw new IOException("[tars] channel is closed: " + endpoint);
        }
        return ch.writeAndFlush(message);
    }

    @Override
    public void close() throws IOException {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        Channel ch = this.channel;
        this.channel = null;
        if (ch != null) {
            ch.close().syncUninterruptibly();
        }
        if (ownsEventLoopGroup) {
            NettyTransportSupport.shutdownGracefully(eventLoopGroup);
        }
    }
}
