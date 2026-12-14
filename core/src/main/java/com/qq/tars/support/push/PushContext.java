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

import io.netty.channel.Channel;

import java.net.SocketAddress;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-connection context passed to {@link PushServerHandler} callbacks.
 * {@link #getConnId()} uniquely identifies the client connection for {@link PushServer#send(long, byte[])}.
 */
public final class PushContext {
    private final long connId;
    private final Channel channel;
    private final SocketAddress remoteAddress;
    private final Map<String, Object> attributes = new ConcurrentHashMap<>();

    public PushContext(long connId, Channel channel) {
        this.connId = connId;
        this.channel = channel;
        this.remoteAddress = channel != null ? channel.remoteAddress() : null;
    }

    /**
     * Unique monotonic connection identifier assigned by {@link PushServer}.
     */
    public long getConnId() {
        return connId;
    }

    /**
     * Underlying Netty channel for this connection.
     */
    public Channel getChannel() {
        return channel;
    }

    /**
     * Remote socket address of the connected push client.
     */
    public SocketAddress getRemoteAddress() {
        return remoteAddress;
    }

    public void setAttribute(String key, Object value) {
        if (value == null) {
            attributes.remove(key);
        } else {
            attributes.put(key, value);
        }
    }

    @SuppressWarnings("unchecked")
    public <T> T getAttribute(String key) {
        return (T) attributes.get(key);
    }

    @Override
    public String toString() {
        return "PushContext{connId=" + connId + ", remoteAddress=" + remoteAddress + '}';
    }
}
