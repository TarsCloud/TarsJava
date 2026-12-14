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

package com.qq.tars.client.rpc.tars;

import com.qq.tars.client.ServantProxyConfig;
import com.qq.tars.client.rpc.ServantProtocolInvoker;
import com.qq.tars.protocol.tars.support.TarsMethodInfo;
import com.qq.tars.rpc.common.InvokeContext;
import com.qq.tars.rpc.common.Invoker;
import com.qq.tars.rpc.common.Url;
import com.qq.tars.rpc.protocol.tars.support.AnalystManager;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class TarsProtocolInvoker<T> extends ServantProtocolInvoker<T> {

    private final ConcurrentHashMap<Method, MethodMeta> methodMetaCache = new ConcurrentHashMap<>();

    private static final class MethodMeta {
        final TarsMethodInfo methodInfo;
        final int[] contextParamIndices;
        final String realFunctionName;

        MethodMeta(TarsMethodInfo methodInfo, int[] contextParamIndices, String realFunctionName) {
            this.methodInfo = methodInfo;
            this.contextParamIndices = contextParamIndices;
            this.realFunctionName = realFunctionName;
        }
    }

    public TarsProtocolInvoker(Class<T> api, ServantProxyConfig config) {
        super(api, config);
        if (AnalystManager.getInstance().getMethodMap(api) == null) {
            AnalystManager.getInstance().registry(api, servantProxyConfig.getSimpleObjectName());
        }
    }

    @Override
    public Invoker<T> create(Class<T> api, Url url) throws Exception {
        if (AnalystManager.getInstance().getMethodMap(api) == null) {
            AnalystManager.getInstance().registry(api, servantProxyConfig.getSimpleObjectName());
        }
        return new TarsInvoker<T>(servantProxyConfig, api, url, getClients(url));
    }

    @Override
    public InvokeContext createContext(Object proxy, Method method, Object[] args) throws Exception {
        MethodMeta meta = methodMetaCache.get(method);
        if (meta == null) {
            meta = computeMethodMeta(method);
            MethodMeta existing = methodMetaCache.putIfAbsent(method, meta);
            if (existing != null) {
                meta = existing;
            }
        }
        return new TarsInvokeContext(method, args, null, meta.methodInfo, meta.contextParamIndices, meta.realFunctionName);
    }

    private MethodMeta computeMethodMeta(Method method) {
        Map<Method, TarsMethodInfo> methodMap = AnalystManager.getInstance().getMethodMap(api);
        if (methodMap == null) {
            AnalystManager.getInstance().registry(api, servantProxyConfig.getSimpleObjectName());
            methodMap = AnalystManager.getInstance().getMethodMap(api);
        }
        TarsMethodInfo methodInfo = methodMap != null ? methodMap.get(method) : null;
        int[] contextParamIndices = TarsInvokeContext.getContextParamIndices(method);
        String realFunctionName = TarsInvokeContext.resolveRealFunctionName(method.getName());
        return new MethodMeta(methodInfo, contextParamIndices, realFunctionName);
    }
}
