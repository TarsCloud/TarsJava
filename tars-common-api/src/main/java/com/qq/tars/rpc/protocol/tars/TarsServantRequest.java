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

import com.qq.tars.common.util.HexUtil;
import com.qq.tars.protocol.tars.TarsInputStream;
import com.qq.tars.rpc.protocol.ServantRequest;
import io.netty.buffer.ByteBuf;
import io.netty.util.ReferenceCountUtil;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

public class TarsServantRequest extends ServantRequest implements java.io.Serializable {
    private static final AtomicInteger INVOKE_REQUEST_ID = new AtomicInteger(0);
    private static final long serialVersionUID = 1L;
    private short version;
    private byte packetType;
    private int messageType;
    private String servantName;
    private String functionName;
    private byte[] data;
    private int timeout = 3000; // iTimeout
    private Map<String, String> status;
    private Map<String, String> context;

    private Class<?> api;

    private transient TarsBodyWriter bodyWriter;
    private transient TarsBodyReader<?> bodyReader;
    private transient Consumer<TarsInputStream> asyncSuccessHandler;
    private transient ByteBuf bodyBuffer;
    private transient Consumer<Object> routeKeyCallback;

    private transient TarsInputStream inputStream;

    private String charsetName;

    private int ret;

    public TarsServantRequest(int requestId) {
        super(requestId);
    }

    public TarsServantRequest() {
        super(nextRequestId());
    }

    /**
     * Generate a non-zero request ID ({@code 0} is reserved for server-initiated push packets).
     */
    public static int nextRequestId() {
        while (true) {
            int cur = INVOKE_REQUEST_ID.get();
            int next = (cur >= Integer.MAX_VALUE - 1 || cur < 0) ? 1 : cur + 1;
            if (INVOKE_REQUEST_ID.compareAndSet(cur, next) && next != 0) {
                return next;
            }
        }
    }

    public TarsInputStream getInputStream() {
        return inputStream;
    }

    public void setInputStream(TarsInputStream inputStream) {
        this.inputStream = inputStream;
    }

    public short getVersion() {
        return version;
    }

    public void setVersion(short version) {
        this.version = version;
    }

    public byte getPacketType() {
        return packetType;
    }

    public void setPacketType(byte packetType) {
        this.packetType = packetType;
    }

    public int getMessageType() {
        return messageType;
    }

    public void setMessageType(int messageType) {
        this.messageType = messageType;
    }

    public String getServantName() {
        return servantName;
    }

    public void setServantName(String servantName) {
        this.servantName = servantName;
    }

    public String getFunctionName() {
        return functionName;
    }

    public void setFunctionName(String functionName) {
        this.functionName = functionName;
    }

    public void setRequestId(int requestId) {
        this.requestId = requestId;
    }

    public byte[] getData() {
        return data;
    }

    public void setData(byte[] data) {
        this.data = data;
    }

    public ByteBuf getBodyBuffer() {
        return bodyBuffer;
    }

    public void setBodyBuffer(ByteBuf bodyBuffer) {
        ByteBuf prev = this.bodyBuffer;
        if (prev != null && prev != bodyBuffer) {
            ReferenceCountUtil.safeRelease(prev);
        }
        this.bodyBuffer = bodyBuffer;
    }

    /**
     * Idempotently release any retained Netty {@link ByteBuf} body slice attached to this request.
     */
    public void releaseBody() {
        ByteBuf buf = this.bodyBuffer;
        if (buf != null) {
            this.bodyBuffer = null;
            ReferenceCountUtil.safeRelease(buf);
        }
    }

    public TarsBodyWriter getBodyWriter() {
        return bodyWriter;
    }

    public void setBodyWriter(TarsBodyWriter bodyWriter) {
        this.bodyWriter = bodyWriter;
    }

    public TarsBodyReader<?> getBodyReader() {
        return bodyReader;
    }

    public void setBodyReader(TarsBodyReader<?> bodyReader) {
        this.bodyReader = bodyReader;
    }

    public Consumer<TarsInputStream> getAsyncSuccessHandler() {
        return asyncSuccessHandler;
    }

    public void setAsyncSuccessHandler(Consumer<TarsInputStream> asyncSuccessHandler) {
        this.asyncSuccessHandler = asyncSuccessHandler;
    }

    public void setRouteKeyCallback(Consumer<Object> routeKeyCallback) {
        this.routeKeyCallback = routeKeyCallback;
    }

    /**
     * Invoked by static dispatchers for operations with a {@code routekey} parameter to trigger
     * passive dyeing checks without reflection.
     */
    public void notifyRouteKey(Object routeKey) {
        Consumer<Object> callback = this.routeKeyCallback;
        if (callback != null && routeKey != null) {
            callback.accept(routeKey);
        }
    }

    public int getTimeout() {
        return timeout;
    }

    public void setTimeout(int timeout) {
        this.timeout = timeout;
    }

    public Map<String, String> getStatus() {
        return status;
    }

    public void setStatus(Map<String, String> status) {
        this.status = status;
    }

    public Map<String, String> getContext() {
        return context;
    }

    public void setContext(Map<String, String> context) {
        this.context = context;
    }

    public boolean isAsync() {
        return getInvokeStatus() == InvokeStatus.ASYNC_CALL || asyncSuccessHandler != null;
    }

    public String getCharsetName() {
        return charsetName;
    }

    public void setCharsetName(String charsetName) {
        this.charsetName = charsetName;
    }

    public int getRet() {
        return ret;
    }

    public void setRet(int ret) {
        this.ret = ret;
    }

    public Class<?> getApi() {
        return api;
    }

    public void setApi(Class<?> api) {
        this.api = api;
    }

    @Override
    public String toString() {
        return "TarsServantRequest{" +
                "version=" + version +
                ", packetType=" + packetType +
                ", messageType=" + messageType +
                ", servantName='" + servantName + '\'' +
                ", functionName='" + functionName + '\'' +
                ", data=" + HexUtil.bytes2HexStr(data) +
                ", timeout=" + timeout +
                ", status=" + status +
                ", context=" + context +
                ", api=" + api +
                ", charsetName='" + charsetName + '\'' +
                ", ret=" + ret +
                '}';
    }
}
