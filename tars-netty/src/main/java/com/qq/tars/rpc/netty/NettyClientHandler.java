package com.qq.tars.rpc.netty;

import com.qq.tars.client.ServantProxyConfig;
import com.qq.tars.client.push.PushCallback;
import com.qq.tars.client.push.PushCallbackDispatcher;
import com.qq.tars.client.rpc.ChannelHandler;
import com.qq.tars.client.rpc.TicketFeature;
import com.qq.tars.rpc.protocol.tars.TarsServantResponse;
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandler.Sharable;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.util.Attribute;
import io.netty.util.AttributeKey;
import java.io.IOException;
import java.util.logging.Level;
import java.util.logging.Logger;

@Sharable
public class NettyClientHandler extends ChannelDuplexHandler {
    private static final Logger logger = Logger.getLogger(NettyClientHandler.class.getName());
    private static final AttributeKey<NettyChannel> CHANNEL_ATTR =
            AttributeKey.valueOf(NettyClientHandler.class, "NETTY_CHANNEL");

    public static NettyChannel getOrAddChannel(Channel ioChannel, ServantProxyConfig config) {
        if (ioChannel == null) {
            return null;
        }
        Attribute<NettyChannel> attr = ioChannel.attr(CHANNEL_ATTR);
        NettyChannel channel = attr.get();
        if (channel == null) {
            NettyChannel nettyChannel = new NettyChannel(ioChannel, config);
            channel = attr.setIfAbsent(nettyChannel);
            if (channel == null) {
                return nettyChannel;
            }
        }
        return channel;
    }

    public static void removeBrokenChannel(Channel channel) {
        if (channel != null && !channel.isActive()) {
            final NettyChannel nettyChannel = channel.attr(CHANNEL_ATTR).getAndSet(null);
            if (nettyChannel != null && logger.isLoggable(Level.INFO)) {
                logger.info("Remove channel [" + nettyChannel + "] from NettyChannelManager");
            }
        }
    }

    private final ServantProxyConfig servantProxyConfig;
    private final ChannelHandler channelHeader;
    private final NettyServantClient client;
    private final boolean hasCustomHandler;

    public NettyClientHandler(ChannelHandler handler, ServantProxyConfig servantProxyConfig) {
        this(handler, servantProxyConfig, null);
    }

    public NettyClientHandler(ChannelHandler handler, ServantProxyConfig servantProxyConfig, NettyServantClient client) {
        this.channelHeader = handler;
        this.servantProxyConfig = servantProxyConfig;
        this.client = client;
        this.hasCustomHandler = handler != null && !(handler instanceof NettyTransporterFactory.InnerDefaultClientHandler);
    }

    @Override
    public void channelActive(ChannelHandlerContext ctx) throws Exception {
        Channel ch = ctx.channel();
        try {
            getOrAddChannel(ch, servantProxyConfig);
            if (hasCustomHandler) {
                channelHeader.connected(ch);
            }
        } finally {
            removeBrokenChannel(ch);
        }
    }

    /**
     * 这里收到了消息
     */
    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
        TarsServantResponse response = (TarsServantResponse) msg;
        final int requestId = response.getRequestId();
        if (logger.isLoggable(Level.FINE)) {
            logger.fine("[tars]netty receive message id is " + requestId);
        }
        if (requestId == 0) {
            PushCallback callback = client != null ? client.getPushCallback() : null;
            if (response.isReconnectMessage()) {
                logger.info("[tars] received _reconnect_ notice from server");
                if (callback != null) {
                    PushCallbackDispatcher.dispatchReconnect(callback);
                }
                if (client != null) {
                    client.handleReconnectNotice();
                }
                return;
            }
            if (callback != null) {
                PushCallbackDispatcher.dispatch(callback, response.getData());
            }
            if (hasCustomHandler) {
                channelHeader.received(ctx.channel(), msg);
            }
            return;
        }
        TicketFeature feature = TicketFeature.removeFeature(requestId);
        if (feature != null) {
            feature.complete(response);
        }
        if (hasCustomHandler) {
            channelHeader.received(ctx.channel(), msg);
        }
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) throws Exception {
        Channel ch = ctx.channel();
        try {
            cause.printStackTrace();
            if (hasCustomHandler) {
                channelHeader.caught(ch, cause);
            }
        } finally {
            removeBrokenChannel(ch);
        }
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) throws Exception {
        Channel ch = ctx.channel();
        try {
            String remote = ch.remoteAddress() != null ? ch.remoteAddress().toString() : "";
            TicketFeature.failChannelFeatures(ch, new IOException("Connection closed: " + remote));
            PushCallback callback = client != null ? client.getPushCallback() : null;
            if (callback != null) {
                PushCallbackDispatcher.dispatchClose(callback, remote);
            }
            if (hasCustomHandler) {
                channelHeader.disconnected(ch);
            }
        } finally {
            removeBrokenChannel(ch);
        }
    }

    @Override
    public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise)
            throws Exception {
        ctx.write(msg, promise);
        if (hasCustomHandler) {
            channelHeader.send(ctx.channel(), msg);
        }
    }

    @Override
    public void userEventTriggered(ChannelHandlerContext ctx, Object evt) throws Exception {
    }

}
