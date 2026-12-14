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
import com.qq.tars.client.ServantProxy;
import com.qq.tars.client.push.PushCallback;
import com.qq.tars.context.TarsContext;
import com.qq.tars.rpc.protocol.tars.TarsServantResponse;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * Convenience helpers for server-to-client push over standard Tars RPC proxies and channels.
 */
public final class PushHelper {

    private PushHelper() {
    }

    /**
     * Register a {@link PushCallback} on a Tars client proxy obtained from {@code Communicator.stringToProxy(...)}.
     */
    public static void setPushCallback(Object proxy, PushCallback callback) {
        asServantProxy(proxy).setPushCallback(callback);
    }

    /**
     * Register a {@link PushCallback} with a custom keep-alive heartbeat interval on a Tars client proxy.
     */
    public static void setPushCallback(Object proxy, PushCallback callback, long keepAliveIntervalMs) {
        asServantProxy(proxy).setPushCallback(callback, keepAliveIntervalMs);
    }

    /**
     * Return the currently registered {@link PushCallback} on a Tars client proxy, or {@code null}.
     */
    public static PushCallback getPushCallback(Object proxy) {
        return asServantProxy(proxy).getPushCallback();
    }

    /**
     * Return the Netty {@link Channel} associated with the current servant invocation,
     * allowing a servant implementation to capture the client connection for later server pushes.
     */
    public static Channel currentChannel() {
        return TarsContext.current().get(TarsContext.CHANNEL);
    }

    /**
     * Push raw bytes to a connected client {@link Channel} as a framed Tars push packet ({@code iRequestId == 0}).
     */
    public static void push(Channel channel, byte[] data) throws IOException {
        if (channel == null || !channel.isActive()) {
            throw new IOException("Client channel is null or inactive");
        }
        channel.writeAndFlush(TarsServantResponse.createPushResponse(data));
    }

    /**
     * Asynchronously push raw bytes to a connected client {@link Channel}.
     */
    public static CompletableFuture<Void> pushAsync(Channel channel, byte[] data) {
        CompletableFuture<Void> future = new CompletableFuture<>();
        if (channel == null || !channel.isActive()) {
            future.completeExceptionally(new IOException("Client channel is null or inactive"));
            return future;
        }
        channel.writeAndFlush(TarsServantResponse.createPushResponse(data))
                .addListener((ChannelFutureListener) cf -> {
                    if (cf.isSuccess()) {
                        future.complete(null);
                    } else {
                        future.completeExceptionally(cf.cause() != null ? cf.cause() : new IOException("Push write failed"));
                    }
                });
        return future;
    }

    /**
     * Send a graceful-disconnect {@code _reconnect_} notice to a connected client {@link Channel}.
     */
    public static void sendReconnect(Channel channel) throws IOException {
        if (channel == null || !channel.isActive()) {
            throw new IOException("Client channel is null or inactive");
        }
        channel.writeAndFlush(TarsServantResponse.createReconnectResponse());
    }

    /**
     * Create a {@link PushClient} backed by a {@link Communicator} and Tars object name
     * (aligned with TarsGo {@code push.NewClient} + {@code comm.StringToProxy}).
     */
    public static PushClient createPushClient(Communicator communicator, String objName, PushCallback callback) {
        return PushClient.create(communicator, objName, callback);
    }

    private static ServantProxy asServantProxy(Object proxy) {
        Objects.requireNonNull(proxy, "proxy");
        if (!(proxy instanceof ServantProxy)) {
            throw new IllegalArgumentException("Object is not a Tars ServantProxy: " + proxy.getClass().getName());
        }
        return (ServantProxy) proxy;
    }
}
