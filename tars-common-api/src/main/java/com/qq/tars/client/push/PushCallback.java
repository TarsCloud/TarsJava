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
package com.qq.tars.client.push;

/**
 * Callback invoked when a server-pushed message ({@code iRequestId == 0}) arrives on a Tars connection.
 */
@FunctionalInterface
public interface PushCallback {

    /**
     * Handle raw bytes pushed from the server.
     *
     * @param data server-pushed payload bytes (never {@code null})
     */
    void onPush(byte[] data);

    /**
     * Invoked asynchronously when the underlying push connection closes
     * (aligned with TarsCpp {@code PushCallback::onClose} and TarsGo push connection lifecycle).
     *
     * @param remoteAddress remote endpoint description, or empty string if unavailable
     */
    default void onClose(String remoteAddress) {
    }

    /**
     * Invoked asynchronously when the server sends a graceful {@code _reconnect_} notice
     * ({@code iRequestId == 0} with {@code sResultDesc == "_reconnect_"}).
     */
    default void onReconnect() {
    }
}
