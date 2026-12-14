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
import com.qq.tars.common.util.CommonUtils;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.server.config.ServantAdapterConfig;
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandler.Sharable;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.handler.timeout.IdleStateEvent;
import io.netty.util.Attribute;
import io.netty.util.AttributeKey;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

@Sharable
public class NettyServerHandler extends ChannelDuplexHandler {
    private static final Logger logger = Logger.getLogger(NettyServerHandler.class.getName());
    private static final AttributeKey<NettyServerChannel> CHANNEL_ATTR =
            AttributeKey.valueOf(NettyServerHandler.class, "NETTY_SERVER_CHANNEL");
    private final Map<String, NettyServerChannel> channels = new ConcurrentHashMap<>();
    private final ChannelHandler handler;
    private final ServantAdapterConfig servantAdapterConfig;
    private final boolean hasCustomSendHandler;

    public Map<String, NettyServerChannel> getChannels() {
        return channels;
    }

    public NettyServerHandler(ServantAdapterConfig servantAdapterConfig, ChannelHandler channelHandler) {
        this.servantAdapterConfig = servantAdapterConfig;
        this.handler = channelHandler;
        this.hasCustomSendHandler = channelHandler != null
                && !(channelHandler instanceof NettyTransporterFactory.InnerDefaultServerHandler);
    }

    static NettyServerChannel getOrAddChannel(Channel ioChannel, ServantAdapterConfig config, ChannelHandler handler) {
        if (ioChannel == null) {
            return null;
        }
        Attribute<NettyServerChannel> attr = ioChannel.attr(CHANNEL_ATTR);
        NettyServerChannel channel = attr.get();
        if (channel == null) {
            NettyServerChannel nettyChannel = new NettyServerChannel(ioChannel, config, handler);
            channel = attr.setIfAbsent(nettyChannel);
            if (channel == null) {
                return nettyChannel;
            }
        }
        return channel;
    }

    public static void removeBrokenChannel(Channel channel) {
        if (channel != null && !channel.isActive()) {
            final NettyServerChannel nettyChannel = channel.attr(CHANNEL_ATTR).getAndSet(null);
            if (nettyChannel != null && logger.isLoggable(Level.INFO)) {
                logger.info(" channel " + nettyChannel + "  removed");
            }
        }
    }

    @Override
    public void channelActive(ChannelHandlerContext ctx) throws Exception {
        Channel ch = ctx.channel();
        NettyServerChannel channel = getOrAddChannel(ch, servantAdapterConfig, handler);
        if (channel != null) {
            SocketAddress remoteAddress = ch.remoteAddress();
            if (remoteAddress instanceof InetSocketAddress) {
                channels.put(CommonUtils.getIPAndPort((InetSocketAddress) remoteAddress), channel);
            }
            handler.connected(ch);
        }
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) throws Exception {
        Channel ch = ctx.channel();
        try {
            SocketAddress remoteAddress = ch.remoteAddress();
            if (remoteAddress instanceof InetSocketAddress) {
                channels.remove(CommonUtils.getIPAndPort((InetSocketAddress) remoteAddress));
            }
            handler.disconnected(ch);
        } finally {
            removeBrokenChannel(ch);
        }
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
        try {
            handler.received(ctx.channel(), msg);
        } catch (Throwable t) {
            if (msg instanceof TarsServantRequest) {
                ((TarsServantRequest) msg).releaseBody();
            }
            throw t;
        }
    }

    @Override
    public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
        ctx.write(msg, promise);
        if (hasCustomSendHandler) {
            handler.send(ctx.channel(), msg);
        }
    }

    @Override
    public void userEventTriggered(ChannelHandlerContext ctx, Object evt) throws Exception {
        if (evt instanceof IdleStateEvent) {
            Channel ch = ctx.channel();
            try {
                ch.close();
            } finally {
                removeBrokenChannel(ch);
            }
        }
        super.userEventTriggered(ctx, evt);
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause)
            throws Exception {
        Channel ch = ctx.channel();
        try {
            handler.caught(ch, cause);
        } finally {
            removeBrokenChannel(ch);
        }
    }
}
