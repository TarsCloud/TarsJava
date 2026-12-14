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

package com.qq.tars.client;

import com.qq.tars.client.push.PushCallback;

public interface ServantProxy {

    Class<?> getApi();

    String getObjectName();

    void refresh();

    void destroy();

    ServantProxyConfig getConfig();

    /**
     * Register a server-push callback on all underlying connections and start automatic keep-alive.
     *
     * @param callback callback invoked asynchronously when {@code iRequestId == 0} push packets arrive
     */
    default void setPushCallback(PushCallback callback) {
    }

    /**
     * Register a server-push callback with a custom keep-alive heartbeat interval.
     *
     * @param callback            callback invoked asynchronously when push packets arrive
     * @param keepAliveIntervalMs periodic {@code tars_ping} interval in milliseconds ({@code <= 0} uses default)
     */
    default void setPushCallback(PushCallback callback, long keepAliveIntervalMs) {
        setPushCallback(callback);
    }

    /**
     * Return the currently registered push callback, or {@code null} if none is set.
     */
    default PushCallback getPushCallback() {
        return null;
    }

    /**
     * Send a synchronous {@code tars_ping} health check to the remote Tars servant.
     */
    default void tars_ping() {
    }

    /**
     * Dynamically replace the proxy's endpoint list at runtime and refresh underlying connections
     * (aligned with TarsCpp {@code ServantProxy::tars_update_endpoints}).
     *
     * @param objectNameWithEndpoints full Tars object string (e.g. {@code "App.Server.Obj@tcp -h 127.0.0.1 -p 10000"})
     */
    default void updateEndpoints(String objectNameWithEndpoints) {
    }
}
