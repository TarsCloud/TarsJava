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
package com.qq.tars.client.rpc;

import com.qq.tars.client.push.PushCallback;
import io.netty.channel.Channel;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;


public interface RPCClient {
    /**
     * send object
     * @param request tarsServantRequest Object
     * @return response Future
     * @throws IOException
     */
    CompletableFuture<Response> send(Request request) throws IOException;

    /**
     * Send a one-way request without waiting for a response.
     *
     * @param request request object
     * @throws IOException when send fails
     */
    default void sendOneWay(Request request) throws IOException {
        send(request);
    }

    /**
     * @return return ioChannel
     */
    Channel getChannel();

    /**
     * @return {@code true} if the underlying connection is open and active
     */
    default boolean isConnected() {
        Channel ch = getChannel();
        return ch != null && ch.isActive();
    }

    /**
     * Register a callback invoked when server-initiated push messages ({@code iRequestId == 0}) arrive.
     *
     * @param callback push callback (may be {@code null} to clear)
     */
    default void setPushCallback(PushCallback callback) {
    }

    /**
     * Return the currently registered push callback, or {@code null}.
     */
    default PushCallback getPushCallback() {
        return null;
    }

    /**
     * Start periodic {@code tars_ping} keep-alive heartbeats on this client connection.
     *
     * @param intervalMs interval in milliseconds ({@code <= 0} uses default)
     */
    default void startAutoKeepAlive(long intervalMs) {
    }

    /**
     * Stop periodic keep-alive heartbeats if running.
     */
    default void stopAutoKeepAlive() {
    }

    /**
     * @throws IOException when close Exception
     */
    void close() throws IOException;

}
