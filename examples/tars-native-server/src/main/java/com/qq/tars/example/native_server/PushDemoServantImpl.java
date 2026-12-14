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
package com.qq.tars.example.native_server;

import com.qq.tars.example.nativedemo.PushDemoServant;
import com.qq.tars.support.push.PushHelper;
import io.netty.channel.Channel;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Push Callback servant ({@code TestApp.NativeServer.PushObj}) that pushes binary frames back to
 * connected clients over the active Tars channel using {@link PushHelper}.
 */
public final class PushDemoServantImpl implements PushDemoServant {

    @Override
    public String subscribe(String topic, byte[] payload) {
        Channel channel = PushHelper.currentChannel();
        if (channel == null || !channel.isActive()) {
            throw new IllegalStateException("No active client channel available for server push");
        }

        byte[] safePayload = payload != null ? payload : new byte[0];
        byte[] prefix = ("push-echo:" + topic + ":").getBytes(StandardCharsets.UTF_8);
        byte[] frame1 = new byte[prefix.length + safePayload.length];
        System.arraycopy(prefix, 0, frame1, 0, prefix.length);
        System.arraycopy(safePayload, 0, frame1, prefix.length, safePayload.length);

        byte[] frame2 = ("push-async:" + topic).getBytes(StandardCharsets.UTF_8);

        try {
            PushHelper.push(channel, frame1);
        } catch (IOException e) {
            throw new RuntimeException("Failed to push immediate binary frame", e);
        }

        channel.eventLoop().schedule(() -> {
            if (channel.isActive()) {
                PushHelper.pushAsync(channel, frame2);
            }
        }, 40L, TimeUnit.MILLISECONDS);

        return "subscribed:" + topic;
    }
}
