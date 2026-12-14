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
package com.qq.tars.transport;

import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;

import java.io.Closeable;
import java.io.IOException;

/**
 * Transport-layer client abstraction encapsulating connection establishment (with DNS resolution),
 * reconnection, frame writing, and lifecycle management.
 */
public interface TransportClient extends Closeable {

    TransportEndpoint getEndpoint();

    void connect() throws IOException;

    void reconnect() throws IOException;

    boolean isConnected();

    boolean isClosed();

    Channel getChannel();

    ChannelFuture writeAndFlush(Object message) throws IOException;

    @Override
    void close() throws IOException;
}
