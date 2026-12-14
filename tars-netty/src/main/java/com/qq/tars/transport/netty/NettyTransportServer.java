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
import com.qq.tars.transport.TransportConfig;
import com.qq.tars.transport.TransportEndpoint;
import com.qq.tars.transport.TransportServer;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.socket.SocketChannel;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Reusable Netty implementation of {@link TransportServer} encapsulating native transport selection,
 * DNS/host bind address resolution, and graceful shutdown.
 */
public class NettyTransportServer implements TransportServer {

    private final TransportEndpoint endpoint;
    private final TransportConfig config;
    private final ChannelInitializer<SocketChannel> childInitializer;
    private final String threadNamePrefix;
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile EventLoopGroup bossGroup;
    private volatile EventLoopGroup workerGroup;
    private volatile Channel serverChannel;
    private volatile InetSocketAddress boundAddress;

    public NettyTransportServer(
            TransportEndpoint endpoint,
            TransportConfig config,
            ChannelInitializer<SocketChannel> childInitializer) {
        this(endpoint, config, "TarsTransportServer", childInitializer);
    }

    public NettyTransportServer(
            TransportEndpoint endpoint,
            TransportConfig config,
            String threadNamePrefix,
            ChannelInitializer<SocketChannel> childInitializer) {
        this.endpoint = Objects.requireNonNull(endpoint, "endpoint");
        this.config = config != null ? config : TransportConfig.defaults();
        this.threadNamePrefix = (threadNamePrefix == null || threadNamePrefix.isEmpty())
                ? "TarsTransportServer"
                : threadNamePrefix;
        this.childInitializer = Objects.requireNonNull(childInitializer, "childInitializer");
    }

    @Override
    public void bind() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        try {
            DnsResolver resolver = NettyTransportSupport.effectiveDnsResolver(config);
            InetSocketAddress bindAddress = NettyTransportSupport.resolveBindAddress(
                    endpoint.getHost(), endpoint.getPort(), resolver);
            bossGroup = NettyTransportSupport.newEventLoopGroup(config.getBossThreads(), threadNamePrefix + "Boss");
            workerGroup = NettyTransportSupport.newEventLoopGroup(config.getIoThreads(), threadNamePrefix + "Worker");
            ServerBootstrap bootstrap = NettyTransportSupport.createServerBootstrap(
                    bossGroup, workerGroup, config, childInitializer);
            ChannelFuture cf = bootstrap.bind(bindAddress).syncUninterruptibly();
            serverChannel = cf.channel();
            boundAddress = (InetSocketAddress) serverChannel.localAddress();
        } catch (IOException e) {
            running.set(false);
            shutdownGroups();
            throw new IllegalStateException("Failed to bind transport server on " + endpoint, e);
        } catch (RuntimeException e) {
            running.set(false);
            shutdownGroups();
            throw e;
        }
    }

    @Override
    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        try {
            Channel ch = serverChannel;
            serverChannel = null;
            if (ch != null) {
                ch.close().syncUninterruptibly();
            }
        } finally {
            shutdownGroups();
        }
    }

    private void shutdownGroups() {
        NettyTransportSupport.shutdownGracefully(bossGroup);
        NettyTransportSupport.shutdownGracefully(workerGroup);
        bossGroup = null;
        workerGroup = null;
    }

    @Override
    public boolean isRunning() {
        Channel ch = serverChannel;
        return running.get() && ch != null && ch.isActive();
    }

    @Override
    public InetSocketAddress getLocalAddress() {
        Channel ch = serverChannel;
        if (ch != null && ch.localAddress() instanceof InetSocketAddress) {
            return (InetSocketAddress) ch.localAddress();
        }
        return boundAddress;
    }

    public Channel getServerChannel() {
        return serverChannel;
    }
}
