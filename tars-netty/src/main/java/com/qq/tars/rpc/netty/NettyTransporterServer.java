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

package com.qq.tars.rpc.netty;

import com.qq.tars.client.rpc.ChannelHandler;
import com.qq.tars.client.rpc.TransporterServer;
import com.qq.tars.common.util.CommonUtils;
import com.qq.tars.common.util.Constants;
import com.qq.tars.common.util.VirtualThreadSupport;
import com.qq.tars.server.config.ServantAdapterConfig;
import com.qq.tars.transport.DnsResolver;
import com.qq.tars.transport.TransportConfig;
import com.qq.tars.transport.netty.NettyTransportSupport;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.handler.flush.FlushConsolidationHandler;
import io.netty.handler.timeout.IdleStateHandler;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import static java.util.concurrent.TimeUnit.MILLISECONDS;

public class NettyTransporterServer implements TransporterServer {
    private static final Logger logger = Logger.getLogger(NettyTransporterServer.class.getName());
    private Map<String, NettyServerChannel> remoteChannels;
    private ServerBootstrap bootstrap;
    private io.netty.channel.Channel serverChannel;

    private EventLoopGroup bossGroup;
    private EventLoopGroup workerGroup;

    private final ServantAdapterConfig servantAdapterConfig;
    private final ChannelHandler channelHandler;
    private final DnsResolver dnsResolver;

    private volatile InetSocketAddress serverInetSocketAddress;

    public NettyTransporterServer(ServantAdapterConfig servantAdapterConfig, ChannelHandler handler) {
        this(servantAdapterConfig, handler, null);
    }

    public NettyTransporterServer(
            ServantAdapterConfig servantAdapterConfig,
            ChannelHandler handler,
            DnsResolver dnsResolver) {
        this.servantAdapterConfig = servantAdapterConfig;
        this.channelHandler = handler;
        this.dnsResolver = dnsResolver;
    }

    public void bind() {
        NettyNativeTransportSelector.Transport transport = NettyTransportSupport.currentTransport();
        if (logger.isLoggable(Level.INFO)) {
            logger.log(Level.INFO, "[tars] server transport={0}", transport);
            if (transport == NettyNativeTransportSelector.Transport.NIO) {
                logger.log(Level.INFO, "[tars] fallback to NIO, {0}", NettyNativeTransportSelector.unavailableCause());
            }
            if (VirtualThreadSupport.isServerVirtualThreadEnabled()) {
                logger.info("[tars] server virtual thread mode enabled");
            }
        }

        TransportConfig transportConfig = TransportConfig.builder()
                .bossThreads(2)
                .ioThreads(Constants.DEFAULT_CORE_POOL_SIZE)
                .reuseAddress(true)
                .tcpNoDelay(true)
                .keepAlive(true)
                .dnsResolver(dnsResolver)
                .build();

        bossGroup = NettyTransportSupport.newEventLoopGroup(transportConfig.getBossThreads(), "NettyServerBoss");
        workerGroup = NettyTransportSupport.newEventLoopGroup(transportConfig.getIoThreads(), "NettyServerWorker");

        final NettyServerHandler nettyServerHandler = new NettyServerHandler(servantAdapterConfig, channelHandler);
        remoteChannels = nettyServerHandler.getChannels();

        bootstrap = NettyTransportSupport.createServerBootstrap(
                bossGroup,
                workerGroup,
                transportConfig,
                new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        int idleTimeoutMs = servantAdapterConfig.getEndpoint().timeout() > 0
                                ? servantAdapterConfig.getEndpoint().timeout()
                                : 60000;
                        ch.pipeline()
                                .addLast("flushConsolidation", new FlushConsolidationHandler(256, true))
                                .addLast("decoder", new TarsDecoder(StandardCharsets.UTF_8, Boolean.TRUE))
                                .addLast("encoder", new TarsEncoder(StandardCharsets.UTF_8))
                                .addLast("server-idle-handler", new IdleStateHandler(0, 0, idleTimeoutMs, MILLISECONDS))
                                .addLast("handler", nettyServerHandler);
                    }
                });

        try {
            DnsResolver effectiveResolver = dnsResolver != null ? dnsResolver : NettyTransportSupport.defaultDnsResolver();
            serverInetSocketAddress = NettyTransportSupport.resolveBindAddress(
                    servantAdapterConfig.getEndpoint().host(),
                    servantAdapterConfig.getEndpoint().port(),
                    effectiveResolver);
        } catch (IOException e) {
            NettyTransportSupport.shutdownGracefully(bossGroup);
            NettyTransportSupport.shutdownGracefully(workerGroup);
            throw new IllegalStateException("Failed to resolve bind address for " + servantAdapterConfig.getEndpoint(), e);
        }

        ChannelFuture channelFuture = bootstrap.bind(serverInetSocketAddress);
        channelFuture.syncUninterruptibly();
        serverChannel = channelFuture.channel();
    }

    protected void shutdown() {
        try {
            if (serverChannel != null) {
                serverChannel.close();
            }
        } catch (Throwable e) {
            logger.log(Level.WARNING, e.getMessage(), e);
        }
        try {
            Collection<NettyServerChannel> channels = getChannels();
            if (channels != null && !channels.isEmpty()) {
                for (NettyServerChannel channel : channels) {
                    try {
                        channel.getChannel().close();
                    } catch (Throwable e) {
                        logger.log(Level.WARNING, e.getMessage(), e);
                    }
                }
            }
        } catch (Throwable e) {
            logger.log(Level.WARNING, e.getMessage(), e);
        }
        try {
            if (bootstrap != null) {
                NettyTransportSupport.shutdownGracefully(bossGroup);
                NettyTransportSupport.shutdownGracefully(workerGroup);
            }
        } catch (Throwable e) {
            logger.log(Level.WARNING, e.getMessage(), e);
        }
    }

    @Override
    public void stop() {
        shutdown();
    }

    public Collection<NettyServerChannel> getChannels() {
        if (this.remoteChannels == null) {
            return Collections.emptySet();
        }
        final Collection<NettyServerChannel> chs = new HashSet<>();
        for (Map.Entry<String, NettyServerChannel> entry : this.remoteChannels.entrySet()) {
            NettyServerChannel channel = entry.getValue();
            if (channel.getChannel().isActive()) {
                chs.add(channel);
            } else {
                remoteChannels.remove(entry.getKey(), channel);
            }
        }
        return chs;
    }

    public NettyServerChannel getChannel(InetSocketAddress remoteAddress) {
        return remoteChannels != null ? remoteChannels.get(CommonUtils.getIPAndPort(remoteAddress)) : null;
    }

    public InetSocketAddress getLocalAddress() {
        if (serverChannel != null && serverChannel.localAddress() instanceof InetSocketAddress) {
            return (InetSocketAddress) serverChannel.localAddress();
        }
        return serverInetSocketAddress;
    }

    public boolean canHandleIdle() {
        return true;
    }
}
