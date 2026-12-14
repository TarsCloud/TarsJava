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

import com.qq.tars.client.rpc.ServantInvokeContext;
import com.qq.tars.common.util.Constants;
import com.qq.tars.protocol.tars.support.TarsMethodInfo;
import com.qq.tars.protocol.util.TarsHelper;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@SuppressWarnings("serial")
public class TarsInvokeContext extends ServantInvokeContext {

    private static final int[] EMPTY_INT_ARRAY = new int[0];
    private static final ConcurrentHashMap<Method, int[]> CONTEXT_PARAM_CACHE = new ConcurrentHashMap<>();

    private final transient Method method;
    private final transient TarsMethodInfo methodInfo;
    private final String realFunctionName;

    public TarsInvokeContext(Method method, Object[] arguments, Map<String, String> attachments) {
        this(method, arguments, attachments, null, getContextParamIndices(method), resolveRealFunctionName(method.getName()));
    }

    public TarsInvokeContext(Method method, Object[] arguments, Map<String, String> attachments,
                             TarsMethodInfo methodInfo, int[] contextParamIndices, String realFunctionName) {
        super(method, arguments, resolveAttachments(arguments, attachments, contextParamIndices));
        this.method = method;
        this.methodInfo = methodInfo;
        this.realFunctionName = realFunctionName;
    }

    public Method getMethod() {
        return method;
    }

    public TarsMethodInfo getMethodInfo() {
        return methodInfo;
    }

    public String getRealFunctionName() {
        return realFunctionName;
    }

    static int[] getContextParamIndices(Method method) {
        int[] cached = CONTEXT_PARAM_CACHE.get(method);
        if (cached != null) {
            return cached;
        }
        Annotation[][] as = method.getParameterAnnotations();
        int count = 0;
        for (int i = 0; i < as.length; i++) {
            if (TarsHelper.isContext(as[i])) {
                count++;
            }
        }
        int[] indices;
        if (count == 0) {
            indices = EMPTY_INT_ARRAY;
        } else {
            indices = new int[count];
            int pos = 0;
            for (int i = 0; i < as.length; i++) {
                if (TarsHelper.isContext(as[i])) {
                    indices[pos++] = i;
                }
            }
        }
        int[] existing = CONTEXT_PARAM_CACHE.putIfAbsent(method, indices);
        return existing != null ? existing : indices;
    }

    static String resolveRealFunctionName(String methodName) {
        if (TarsHelper.isAsync(methodName)) {
            return methodName.substring(Constants.TARS_METHOD_ASYNC_START_WITH.length());
        }
        if (TarsHelper.isPromiseFuture(methodName)) {
            return methodName.substring(Constants.TARS_METHOD_PROMISE_START_WITH.length());
        }
        return methodName;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> resolveAttachments(Object[] arguments, Map<String, String> attachments,
                                                          int[] contextParamIndices) {
        if (contextParamIndices == null || contextParamIndices.length == 0 || arguments == null) {
            return attachments != null ? attachments : Collections.emptyMap();
        }
        Map<String, String> result = attachments;
        for (int i = 0; i < contextParamIndices.length; i++) {
            int idx = contextParamIndices[i];
            if (idx < arguments.length && arguments[idx] != null) {
                Map<String, String> ctxMap = (Map<String, String>) arguments[idx];
                if (!ctxMap.isEmpty()) {
                    if (result == null) {
                        result = new HashMap<>(ctxMap);
                    } else {
                        result.putAll(ctxMap);
                    }
                }
            }
        }
        return result != null ? result : Collections.emptyMap();
    }

    private Map<String, String> ensureMutableAttachments() {
        Map<String, String> map = super.getAttachments();
        if (map == Collections.<String, String>emptyMap()) {
            map = new HashMap<>();
            super.setAttachments(map);
        }
        return map;
    }

    @Override
    public void setAttachment(String key, String value) {
        ensureMutableAttachments().put(key, value);
    }

    @Override
    public void setAttachmentIfAbsent(String key, String value) {
        ensureMutableAttachments().putIfAbsent(key, value);
    }

    @Override
    public void addAttachments(Map<String, String> attachments) {
        if (attachments != null && !attachments.isEmpty()) {
            ensureMutableAttachments().putAll(attachments);
        }
    }

    @Override
    public void addAttachmentsIfAbsent(Map<String, String> attachments) {
        if (attachments == null || attachments.isEmpty()) {
            return;
        }
        Map<String, String> map = ensureMutableAttachments();
        for (Map.Entry<String, String> entry : attachments.entrySet()) {
            map.putIfAbsent(entry.getKey(), entry.getValue());
        }
    }
}
