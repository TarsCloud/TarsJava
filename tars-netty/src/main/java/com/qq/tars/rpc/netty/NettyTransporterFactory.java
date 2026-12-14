package com.qq.tars.rpc.netty;

import com.qq.tars.client.ServantProxyConfig;
import com.qq.tars.client.rpc.*;
import com.qq.tars.common.util.VirtualThreadSupport;
import com.qq.tars.protocol.util.TarsHelper;
import com.qq.tars.rpc.common.Url;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.rpc.protocol.tars.TarsServantResponse;
import com.qq.tars.server.config.ServantAdapterConfig;
import com.qq.tars.server.core.Processor;
import io.netty.channel.Channel;

/**
 * The netty implementation of TransporterFactory.
 * Used to connect to a tars server node(client-side) or listen an ip:port(server-side)
 *
 * @author TimmyYu
 * @author kongyuanyuan
 */
public class NettyTransporterFactory implements TransporterFactory {
    /**
     * Connect with a server node using the given servant config.
     *
     * @param url                server node url
     * @param servantProxyConfig servant config
     * @return rpc client instance
     */
    @Override
    public RPCClient connect(Url url, ServantProxyConfig servantProxyConfig) {
        return connect(url, servantProxyConfig, InnerDefaultClientHandler.INSTANCE);
    }

    /**
     * Connect with a server node using the given servant config and channel handler.
     *
     * @param url                server node url
     * @param servantProxyConfig servant config
     * @param channelHandler     custom channel handler. Can be used in unit tests.
     * @return rpc client instance
     */
    @Override
    public NettyServantClient connect(Url url, ServantProxyConfig servantProxyConfig, ChannelHandler channelHandler) {
        return new NettyServantClient(url, servantProxyConfig, channelHandler);
    }

    /**
     * Get the server instance for transportation which can be used to bind ip/port with {@link TransporterServer#bind()} method.
     *
     * @param servantAdapterConfig the servant adapter config which is provided by the platform.
     * @param processor            the request processor.
     * @return transporter server instance
     * @see com.qq.tars.server.core.Processor
     */
    @Override
    public TransporterServer getTransporterServer(ServantAdapterConfig servantAdapterConfig, Processor processor) {
        return new NettyTransporterServer(servantAdapterConfig, new InnerDefaultServerHandler(processor));
    }

    static final class InnerDefaultClientHandler implements ChannelHandler {
        static final InnerDefaultClientHandler INSTANCE = new InnerDefaultClientHandler();

        @Override
        public void connected(Channel channel) {

        }

        @Override
        public void disconnected(Channel channel) {

        }

        @Override
        public void send(Channel channel, Object message) {

        }

        @Override
        public void received(Channel channel, Object message) {
            // TicketFeature removal and completion are already handled directly by NettyClientHandler.channelRead.
        }

        @Override
        public void caught(Channel channel, Throwable exception) {

        }

        @Override
        public void destroy() {

        }
    }

    static final class InnerDefaultServerHandler implements ChannelHandler {

        public final Processor processor;

        public InnerDefaultServerHandler(Processor processor) {
            this.processor = processor;
        }

        @Override
        public void connected(Channel channel) {

        }

        @Override
        public void disconnected(Channel channel) {

        }

        @Override
        public void send(Channel channel, Object message) {

        }

        @Override
        public void received(Channel channel, Object message) {
            if (!VirtualThreadSupport.isServerVirtualThreadEnabled()) {
                processAndWrite(channel, (Request) message);
                return;
            }
            Runnable processTask = () -> processAndWrite(channel, (Request) message);
            if (!VirtualThreadSupport.executeServerTask(processTask)) {
                processAndWrite(channel, (Request) message);
            }
        }

        private void processAndWrite(Channel channel, Request request) {
            try {
                Response response = processor.process(request, channel);
                if (response != null && !response.isAsyncMode() && channel.isWritable()) {
                    if (response instanceof TarsServantResponse
                            && ((TarsServantResponse) response).getPacketType() == TarsHelper.ONEWAY) {
                        return;
                    }
                    channel.writeAndFlush(response, channel.voidPromise());
                }
            } finally {
                if (request instanceof TarsServantRequest) {
                    ((TarsServantRequest) request).releaseBody();
                }
            }
        }

        @Override
        public void caught(Channel channel, Throwable exception) {

        }

        @Override
        public void destroy() {

        }
    }
}
