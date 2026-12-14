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
import com.qq.tars.protocol.util.TarsHelper;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

@SuppressWarnings("serial")
public class TarsInvokeContext extends ServantInvokeContext {

    private final String realFunctionName;

    public TarsInvokeContext(String methodName, Map<String, String> attachments) {
        super(methodName, attachments != null ? attachments : Collections.emptyMap());
        this.realFunctionName = resolveRealFunctionName(methodName);
    }

    public String getRealFunctionName() {
        return realFunctionName;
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
