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

package com.qq.tars.server.core;


import com.qq.tars.client.rpc.Request;
import com.qq.tars.client.rpc.Response;

import java.util.HashMap;
import java.util.Map;

public final class Context<REQ extends Request, RESP extends Response> {

    private REQ request = null;

    private RESP response = null;

    private long startTime;
    private boolean hasStartTime;
    private Object startTimeObj;
    private Object clientIp;
    private Object appName;
    private Object serviceName;
    private Object methodName;
    private Object sessionData;

    private Map<String, Object> attributes;

    public static final String INTERNAL_START_TIME = "internal.startTime";

    public static final String INTERNAL_CLIENT_IP = "internal.requestIp";

    public static final String INTERNAL_APP_NAME = "internal.requestApp";

    public static final String INTERNAL_SERVICE_NAME = "internal.requestService";

    public static final String INTERNAL_METHOD_NAME = "internal.requestMethod";

    public static final String INTERNAL_SESSION_DATA = "internal.sessionData";

    public Context(REQ req, RESP resp) {
        this.request = req;
        this.response = resp;
    }

    void initInternal(long startTime, String clientIp, String serviceName, String methodName, Object sessionData) {
        this.startTime = startTime;
        this.hasStartTime = true;
        this.startTimeObj = null;
        this.clientIp = clientIp;
        this.serviceName = serviceName;
        this.methodName = methodName;
        this.sessionData = sessionData;
    }

    public REQ request() {
        return this.request;
    }

    public RESP response() {
        return this.response;
    }

    @SuppressWarnings("unchecked")
    public <T> T getAttribute(String name) {
        return (T) getAttribute(name, null);
    }

    @SuppressWarnings("unchecked")
    public <T> T getAttribute(String name, T defaultValue) {
        Object value;
        if (name != null) {
            switch (name) {
                case INTERNAL_START_TIME:
                    if (startTimeObj != null) {
                        return (T) startTimeObj;
                    }
                    return hasStartTime ? (T) Long.valueOf(startTime) : defaultValue;
                case INTERNAL_CLIENT_IP:
                    value = clientIp;
                    return value == null ? defaultValue : (T) value;
                case INTERNAL_APP_NAME:
                    value = appName;
                    return value == null ? defaultValue : (T) value;
                case INTERNAL_SERVICE_NAME:
                    value = serviceName;
                    return value == null ? defaultValue : (T) value;
                case INTERNAL_METHOD_NAME:
                    value = methodName;
                    return value == null ? defaultValue : (T) value;
                case INTERNAL_SESSION_DATA:
                    value = sessionData;
                    return value == null ? defaultValue : (T) value;
                default:
                    break;
            }
        }
        if (attributes == null) {
            return defaultValue;
        }
        value = attributes.get(name);
        if (value == null) return defaultValue;
        return (T) value;
    }

    public <T> void setAttribute(String name, T value) {
        if (name != null) {
            switch (name) {
                case INTERNAL_START_TIME:
                    if (value instanceof Long) {
                        this.startTime = ((Long) value).longValue();
                        this.hasStartTime = true;
                        this.startTimeObj = value;
                    } else {
                        this.hasStartTime = false;
                        this.startTimeObj = value;
                    }
                    return;
                case INTERNAL_CLIENT_IP:
                    this.clientIp = value;
                    return;
                case INTERNAL_APP_NAME:
                    this.appName = value;
                    return;
                case INTERNAL_SERVICE_NAME:
                    this.serviceName = value;
                    return;
                case INTERNAL_METHOD_NAME:
                    this.methodName = value;
                    return;
                case INTERNAL_SESSION_DATA:
                    this.sessionData = value;
                    return;
                default:
                    break;
            }
        }
        if (this.attributes == null) {
            this.attributes = new HashMap<String, Object>(4);
        }
        this.attributes.put(name, value);
    }
}
