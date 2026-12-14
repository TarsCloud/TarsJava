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
import com.qq.tars.common.util.Constants;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Base class extended by all {@code tarsc}-generated static {@code *PrxProxy} implementations.
 * Implements {@link ServantProxy} directly without {@code java.lang.reflect.Proxy}.
 */
public abstract class AbstractTarsProxy implements ServantProxy {

    protected final TarsProxyInvoker invoker;

    protected AbstractTarsProxy(TarsProxyInvoker invoker) {
        this.invoker = Objects.requireNonNull(invoker, "invoker");
    }

    public TarsProxyInvoker _tarsInvoker() {
        return this.invoker;
    }

    @Override
    public Class<?> getApi() {
        return invoker.getApi();
    }

    @Override
    public String getObjectName() {
        return invoker.getObjectName();
    }

    @Override
    public void refresh() {
        invoker.refresh();
    }

    @Override
    public void destroy() {
        invoker.destroy();
    }

    @Override
    public ServantProxyConfig getConfig() {
        return invoker.getConfig();
    }

    @Override
    public void setPushCallback(PushCallback callback) {
        invoker.setPushCallback(callback);
    }

    @Override
    public void setPushCallback(PushCallback callback, long keepAliveIntervalMs) {
        invoker.setPushCallback(callback, keepAliveIntervalMs);
    }

    @Override
    public PushCallback getPushCallback() {
        return invoker.getPushCallback();
    }

    @Override
    public void tars_ping() {
        invoker.tars_ping();
    }

    @Override
    public void updateEndpoints(String objectNameWithEndpoints) {
        invoker.updateEndpoints(objectNameWithEndpoints);
    }

    /**
     * Populate {@link Constants#TARS_HASH} in the invocation context when a parameter is annotated
     * with {@code routekey} and the caller did not already specify an explicit hash.
     */
    protected static Map<String, String> withRouteKey(Map<String, String> ctx, Object routeKey) {
        if (routeKey == null) {
            return ctx;
        }
        if (ctx != null && ctx.containsKey(Constants.TARS_HASH)) {
            return ctx;
        }
        Map<String, String> merged = (ctx == null || ctx.isEmpty()) ? new HashMap<>(4) : new HashMap<>(ctx);
        long rawHash;
        if (routeKey instanceof Number) {
            rawHash = ((Number) routeKey).longValue();
        } else {
            rawHash = routeKey.toString().hashCode();
        }
        long nonNegativeHash = (rawHash == Long.MIN_VALUE) ? 0L : Math.abs(rawHash);
        merged.put(Constants.TARS_HASH, String.valueOf(nonNegativeHash));
        return merged;
    }
}
