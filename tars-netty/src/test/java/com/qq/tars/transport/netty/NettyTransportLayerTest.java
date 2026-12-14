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

import com.qq.tars.transport.CachingDnsResolver;
import com.qq.tars.transport.DnsResolver;
import com.qq.tars.transport.TransportConfig;
import com.qq.tars.transport.TransportEndpoint;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.socket.SocketChannel;
import io.netty.handler.codec.LineBasedFrameDecoder;
import io.netty.handler.codec.string.StringDecoder;
import io.netty.handler.codec.string.StringEncoder;
import io.netty.resolver.AddressResolver;
import io.netty.resolver.AddressResolverGroup;
import org.junit.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * Unit and loopback integration tests for {@link NettyDnsResolver}, {@link NettyTransportServer},
 * {@link NettyTransportClient}, and {@link NettyTransportSupport} multi-IP DNS failover.
 */
public class NettyTransportLayerTest {

    @Test
    public void testNettyDnsResolverLocalhostLiteralsAndResolverGroup() throws Exception {
        try (NettyDnsResolver resolver = new NettyDnsResolver()) {
            assertEquals("127.0.0.1", resolver.resolve("127.0.0.1").getHostAddress());
            assertTrue(resolver.resolve("::1").isLoopbackAddress());

            List<InetAddress> localhostAddrs = resolver.resolveAll("localhost");
            assertNotNull(localhostAddrs);
            assertFalse(localhostAddrs.isEmpty());
            assertTrue(localhostAddrs.get(0).isLoopbackAddress());

            List<InetAddress> asyncAddrs = resolver.resolveAllAsync("localhost").get(5, TimeUnit.SECONDS);
            assertFalse(asyncAddrs.isEmpty());

            AddressResolverGroup<InetSocketAddress> group = resolver.toNettyResolverGroup();
            try {
                AddressResolver<InetSocketAddress> nettyAddrResolver =
                        group.getResolver(NettyTransportSupport.sharedClientEventLoopGroup().next());
                InetSocketAddress resolved = nettyAddrResolver
                        .resolve(InetSocketAddress.createUnresolved("localhost", 18080))
                        .syncUninterruptibly()
                        .getNow();
                assertFalse(resolved.isUnresolved());
                assertEquals(18080, resolved.getPort());
                assertTrue(resolved.getAddress().isLoopbackAddress());
            } finally {
                group.close();
            }
        }
    }

    @Test
    public void testNettyTransportServerAndClientWithCustomDnsAndReconnect() throws Exception {
        AtomicInteger dnsCalls = new AtomicInteger(0);
        DnsResolver customDns = new CachingDnsResolver(host -> {
            dnsCalls.incrementAndGet();
            if ("bind.tars.local".equals(host) || "echo.tars.local".equals(host)) {
                return Collections.singletonList(InetAddress.getByAddress(host, new byte[]{127, 0, 0, 1}));
            }
            throw new UnknownHostException("Unknown test host: " + host);
        }, 30_000L, 5_000L);

        TransportConfig serverCfg = TransportConfig.builder()
                .bossThreads(1)
                .ioThreads(2)
                .dnsResolver(customDns)
                .build();

        NettyTransportServer server = new NettyTransportServer(
                TransportEndpoint.ofTcp("bind.tars.local", 0),
                serverCfg,
                "TestEchoTransport",
                new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        ch.pipeline()
                                .addLast(new LineBasedFrameDecoder(1024))
                                .addLast(new StringDecoder(StandardCharsets.UTF_8))
                                .addLast(new StringEncoder(StandardCharsets.UTF_8))
                                .addLast(new SimpleChannelInboundHandler<String>() {
                                    @Override
                                    protected void channelRead0(ChannelHandlerContext ctx, String msg) {
                                        ctx.writeAndFlush("echo:" + msg + "\n");
                                    }
                                });
                    }
                });

        server.bind();
        try {
            assertTrue(server.isRunning());
            int port = server.getPort();
            assertTrue(port > 0);

            BlockingQueue<String> replies = new LinkedBlockingQueue<>();
            TransportConfig clientCfg = TransportConfig.builder()
                    .connectTimeoutMs(3000)
                    .dnsResolver(customDns)
                    .build();

            try (NettyTransportClient client = new NettyTransportClient(
                    TransportEndpoint.ofTcp("echo.tars.local", port),
                    clientCfg,
                    new ChannelInitializer<SocketChannel>() {
                        @Override
                        protected void initChannel(SocketChannel ch) {
                            ch.pipeline()
                                    .addLast(new LineBasedFrameDecoder(1024))
                                    .addLast(new StringDecoder(StandardCharsets.UTF_8))
                                    .addLast(new StringEncoder(StandardCharsets.UTF_8))
                                    .addLast(new SimpleChannelInboundHandler<String>() {
                                        @Override
                                        protected void channelRead0(ChannelHandlerContext ctx, String msg) {
                                            replies.offer(msg);
                                        }
                                    });
                        }
                    })) {
                client.connect();
                assertTrue(client.isConnected());

                client.writeAndFlush("hello-transport\n").syncUninterruptibly();
                assertEquals("echo:hello-transport", replies.poll(2, TimeUnit.SECONDS));

                // Close underlying socket and verify transparent reconnect via writeAndFlush
                client.getChannel().close().syncUninterruptibly();
                assertFalse(client.isConnected());

                client.writeAndFlush("after-reconnect\n").syncUninterruptibly();
                assertEquals("echo:after-reconnect", replies.poll(2, TimeUnit.SECONDS));
                assertTrue(client.isConnected());
            }

            // Both bind.tars.local and echo.tars.local were resolved once each and cached
            assertEquals(2, dnsCalls.get());
        } finally {
            server.stop();
            assertFalse(server.isRunning());
        }
    }

    /**
     * Verifies multi-IP DNS failover: server listens strictly on IPv4 {@code 127.0.0.1:<port>},
     * while custom DNS resolves {@code "failover.tars.local"} to {@code [::1, 127.0.0.1]}.
     * {@link NettyTransportSupport#connect} tries {@code [::1]:<port>} (refused) and seamlessly
     * fails over to {@code 127.0.0.1:<port>}.
     */
    @Test
    public void testMultiIpDnsFailoverAcrossCandidates() throws Exception {
        NettyTransportServer ipv4OnlyServer = new NettyTransportServer(
                TransportEndpoint.ofTcp("127.0.0.1", 0),
                TransportConfig.builder().bossThreads(1).ioThreads(1).build(),
                "TestFailoverServer",
                new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        ch.pipeline()
                                .addLast(new LineBasedFrameDecoder(1024))
                                .addLast(new StringDecoder(StandardCharsets.UTF_8))
                                .addLast(new StringEncoder(StandardCharsets.UTF_8))
                                .addLast(new SimpleChannelInboundHandler<String>() {
                                    @Override
                                    protected void channelRead0(ChannelHandlerContext ctx, String msg) {
                                        ctx.writeAndFlush("ok:" + msg + "\n");
                                    }
                                });
                    }
                });

        ipv4OnlyServer.bind();
        try {
            int port = ipv4OnlyServer.getPort();
            InetAddress ipv6Loopback = InetAddress.getByName("::1");
            InetAddress ipv4Loopback = InetAddress.getByAddress("failover.tars.local", new byte[]{127, 0, 0, 1});

            DnsResolver failoverResolver = host -> {
                if ("failover.tars.local".equals(host)) {
                    return Arrays.asList(ipv6Loopback, ipv4Loopback);
                }
                throw new UnknownHostException(host);
            };

            BlockingQueue<String> replies = new LinkedBlockingQueue<>();
            TransportConfig clientCfg = TransportConfig.builder()
                    .connectTimeoutMs(3000)
                    .dnsResolver(failoverResolver)
                    .build();

            try (NettyTransportClient client = new NettyTransportClient(
                    TransportEndpoint.ofTcp("failover.tars.local", port),
                    clientCfg,
                    new ChannelInitializer<SocketChannel>() {
                        @Override
                        protected void initChannel(SocketChannel ch) {
                            ch.pipeline()
                                    .addLast(new LineBasedFrameDecoder(1024))
                                    .addLast(new StringDecoder(StandardCharsets.UTF_8))
                                    .addLast(new StringEncoder(StandardCharsets.UTF_8))
                                    .addLast(new SimpleChannelInboundHandler<String>() {
                                        @Override
                                        protected void channelRead0(ChannelHandlerContext ctx, String msg) {
                                            replies.offer(msg);
                                        }
                                    });
                        }
                    })) {
                client.connect();
                assertTrue(client.isConnected());
                InetSocketAddress remote = (InetSocketAddress) client.getChannel().remoteAddress();
                assertEquals("127.0.0.1", remote.getAddress().getHostAddress());

                client.writeAndFlush("failover-works\n").syncUninterruptibly();
                assertEquals("ok:failover-works", replies.poll(2, TimeUnit.SECONDS));
            }
        } finally {
            ipv4OnlyServer.stop();
        }
    }
}
