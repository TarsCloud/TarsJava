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
package com.qq.tars.rpc.protocol.tars;

import com.qq.tars.client.ServantProxy;
import com.qq.tars.client.ServantProxyConfig;
import com.qq.tars.client.push.PushCallback;
import com.qq.tars.protocol.tars.TarsInputStream;
import com.qq.tars.rpc.protocol.tars.support.TarsAbstractCallback;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Low-level zero-reflection client RPC invoker backing {@code tarsc}-generated {@code *PrxProxy} classes.
 */
public interface TarsProxyInvoker extends ServantProxy {

    @Override
    String getObjectName();

    @Override
    Class<?> getApi();

    @Override
    ServantProxyConfig getConfig();

    @Override
    void destroy();

    @Override
    void refresh();

    @Override
    void setPushCallback(PushCallback callback);

    @Override
    void setPushCallback(PushCallback callback, long keepAliveIntervalMs);

    @Override
    PushCallback getPushCallback();

    @Override
    void updateEndpoints(String objectNameWithEndpoints);

    @Override
    void tars_ping();

    <R> R invokeSync(
            String functionName,
            TarsBodyWriter writer,
            TarsBodyReader<R> reader,
            Map<String, String> context);

    void invokeAsync(
            String functionName,
            TarsBodyWriter writer,
            TarsAbstractCallback callback,
            Consumer<TarsInputStream> onSuccess,
            Map<String, String> context);

    <R> CompletableFuture<R> invokePromise(
            String functionName,
            TarsBodyWriter writer,
            TarsBodyReader<R> reader,
            Map<String, String> context);
}
