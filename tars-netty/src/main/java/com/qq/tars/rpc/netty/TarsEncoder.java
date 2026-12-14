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
package com.qq.tars.rpc.netty;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.qq.tars.client.rpc.ProtocolException;
import com.qq.tars.client.rpc.Request;
import com.qq.tars.client.rpc.Response;
import com.qq.tars.common.support.Holder;
import com.qq.tars.common.util.Constants;
import com.qq.tars.common.util.JsonProvider;
import com.qq.tars.common.util.StringUtils;
import com.qq.tars.protocol.tars.TarsOutputStream;
import com.qq.tars.protocol.tars.TarsStructBase;
import com.qq.tars.protocol.tars.support.TarsMethodInfo;
import com.qq.tars.protocol.tars.support.TarsMethodParameterInfo;
import com.qq.tars.protocol.util.TarsHelper;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.rpc.protocol.tars.TarsServantResponse;
import com.qq.tars.rpc.protocol.tars.support.AnalystManager;
import com.qq.tars.rpc.protocol.tup.UniAttribute;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufAllocator;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.MessageToByteEncoder;
import java.lang.annotation.Annotation;
import java.nio.charset.Charset;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

public class TarsEncoder extends MessageToByteEncoder<Object> {
    private static final Logger logger = Logger.getLogger(TarsEncoder.class.getName());
    private static final byte[] EMPTY_BYTES = new byte[0];
    protected Charset charset = Constants.DEFAULT_CHARSET;

    public TarsEncoder(Charset charset) {
        this.charset = charset != null ? charset : Constants.DEFAULT_CHARSET;
    }

    @Override
    protected void encode(ChannelHandlerContext channelHandlerContext, Object o, ByteBuf out) throws Exception {
        if (o instanceof Request) {
            final int startIdx = out.writerIndex();
            try {
                encodeRequestInto((TarsServantRequest) o, out);
                if (logger.isLoggable(Level.FINE)) {
                    logger.fine("[tars] write data size is  " + out.getInt(startIdx));
                }
            } catch (Exception e) {
                out.writerIndex(startIdx);
                logger.log(Level.WARNING, e.getMessage(), e);
            }
        } else if (o instanceof Response) {
            TarsServantResponse response = (TarsServantResponse) o;
            if (response.getPacketType() == TarsHelper.ONEWAY) {
                return;
            }
            final int startIdx = out.writerIndex();
            encodeResponseInto(response, out);
            if (logger.isLoggable(Level.FINE)) {
                logger.fine("[tars] write data size is  " + out.getInt(startIdx));
            }
        } else {
            throw new ProtocolException("[tars] cannot support type");
        }
    }

    private static void writeEmptySimpleList(TarsOutputStream os, int tag) {
        os.writeHead(TarsStructBase.SIMPLE_LIST, tag);
        os.writeHead(TarsStructBase.BYTE, 0);
        os.writeHead(TarsStructBase.ZERO_TAG, 0);
    }

    private static void writeStringMap(TarsOutputStream os, Map<String, String> map, int tag) {
        if (map == null || map.isEmpty()) {
            os.writeHead(TarsStructBase.MAP, tag);
            os.writeHead(TarsStructBase.ZERO_TAG, 0);
        } else {
            os.write(map, tag);
        }
    }

    public ByteBuf encodeRequest(ByteBufAllocator allocator, Request req) throws ProtocolException {
        ByteBuf out = allocator.buffer();
        try {
            encodeRequestInto((TarsServantRequest) req, out);
            return out;
        } catch (Throwable t) {
            out.release();
            if (t instanceof ProtocolException) {
                throw (ProtocolException) t;
            }
            if (t instanceof RuntimeException) {
                throw (RuntimeException) t;
            }
            if (t instanceof Error) {
                throw (Error) t;
            }
            throw new ProtocolException("failed to encode tars request", t);
        }
    }

    protected void encodeRequestInto(TarsServantRequest request, ByteBuf out) throws ProtocolException {
        final int startIdx = out.writerIndex();
        try {
            request.setCharsetName(this.charset.name());
            TarsOutputStream os = new TarsOutputStream(out);
            os.setServerEncoding(this.charset);
            out.writeInt(0);
            os.write(request.getVersion(), 1);
            os.write(request.getPacketType(), 2);
            os.write(request.getMessageType(), 3);
            os.write(request.getRequestId(), 4);
            String servantName = request.getServantName();
            os.write(servantName != null ? servantName : "", 5);
            String functionName = request.getFunctionName();
            os.write(functionName != null ? functionName : "", 6);

            TarsMethodInfo methodInfo = request.getMethodInfo();
            if (methodInfo == null) {
                byte[] rawData = request.getData();
                if (rawData == null || rawData.length == 0) {
                    writeEmptySimpleList(os, 7);
                } else {
                    os.write(rawData, 7);
                }
            } else {
                Object[] parameters = request.getMethodParameters();
                List<TarsMethodParameterInfo> parameterInfoList = methodInfo.getParametersList();
                if (parameters == null || parameterInfoList == null || parameterInfoList.isEmpty()) {
                    writeEmptySimpleList(os, 7);
                } else {
                    os.writeHead(TarsStructBase.SIMPLE_LIST, 7);
                    os.writeHead(TarsStructBase.BYTE, 0);
                    os.writeHead(TarsStructBase.INT, 0);
                    final int bodyLenPos = out.writerIndex();
                    out.writeInt(0);
                    final int bodyStart = out.writerIndex();
                    encodeRequestParams(os, request, parameterInfoList, parameters);
                    out.setInt(bodyLenPos, out.writerIndex() - bodyStart);
                }
            }

            os.write(request.getTimeout(), 8);
            writeStringMap(os, request.getContext(), 9);
            writeStringMap(os, request.getStatus(), 10);

            final int length = out.writerIndex() - startIdx;
            if (length > TarsHelper.PACKAGE_MAX_LENGTH || length <= 0) {
                throw new ProtocolException("the length header of the package must be between 0~10M bytes. data length:" + Integer.toHexString(length));
            }
            out.setInt(startIdx, length);
        } catch (Exception e) {
            out.writerIndex(startIdx);
            if (e instanceof ProtocolException) {
                throw (ProtocolException) e;
            }
            throw new ProtocolException("failed to encode tars request", e);
        }
    }

    protected void encodeRequestParams(ByteBuf byteBuf, TarsServantRequest request) throws ProtocolException {
        TarsMethodInfo methodInfo = request.getMethodInfo();
        if (methodInfo == null) {
            byte[] rawData = request.getData();
            if (rawData != null && rawData.length > 0) {
                byteBuf.writeBytes(rawData);
            }
            return;
        }
        Object[] parameter = request.getMethodParameters();
        List<TarsMethodParameterInfo> parameterInfoList = methodInfo.getParametersList();
        if (parameter == null || parameterInfoList == null || parameterInfoList.isEmpty()) {
            return;
        }
        TarsOutputStream os = new TarsOutputStream(byteBuf);
        os.setServerEncoding(this.charset);
        encodeRequestParams(os, request, parameterInfoList, parameter);
    }

    private void encodeRequestParams(
            TarsOutputStream os,
            TarsServantRequest request,
            List<TarsMethodParameterInfo> parameterInfoList,
            Object[] parameter) throws ProtocolException {
        final boolean isAsync = request.isAsync();
        for (int i = 0, size = parameterInfoList.size(); i < size; i++) {
            TarsMethodParameterInfo parameterInfo = parameterInfoList.get(i);
            Annotation[] annotations = parameterInfo.getAnnotations();
            if (TarsHelper.isContext(annotations) || TarsHelper.isCallback(annotations)) {
                continue;
            }
            int order = parameterInfo.getOrder();
            Object value = parameter[isAsync ? order : order - 1];
            if (value == null) {
                continue;
            }
            if (TarsHelper.isHolder(annotations)) {
                if (value instanceof Holder<?>) {
                    value = ((Holder<?>) value).value;
                } else {
                    try {
                        value = TarsHelper.getHolderValue(value);
                    } catch (Exception e) {
                        throw new ProtocolException(e);
                    }
                }
                if (value != null) {
                    os.write(value, order);
                }
            } else {
                os.write(value, order);
            }
        }
    }

    public ByteBuf encodeResponse(ByteBufAllocator allocator, Response resp) throws ProtocolException {
        TarsServantResponse response = (TarsServantResponse) resp;
        if (response.getPacketType() == TarsHelper.ONEWAY) {
            return null;
        }
        ByteBuf out = allocator.buffer();
        try {
            encodeResponseInto(response, out);
            return out;
        } catch (Throwable t) {
            out.release();
            if (t instanceof ProtocolException) {
                throw (ProtocolException) t;
            }
            if (t instanceof RuntimeException) {
                throw (RuntimeException) t;
            }
            if (t instanceof Error) {
                throw (Error) t;
            }
            throw new ProtocolException("failed to encode tars response", t);
        }
    }

    protected void encodeResponseInto(TarsServantResponse response, ByteBuf out) throws ProtocolException {
        final int startIdx = out.writerIndex();
        TarsOutputStream jos = new TarsOutputStream(out);
        jos.setServerEncoding(charset);
        try {
            out.writeInt(0);
            final short version = response.getVersion();
            jos.write(version, 1);
            jos.write(response.getPacketType(), 2);

            if (version == TarsHelper.VERSION) {
                jos.write(response.getRequestId(), 3);
                jos.write(response.getMessageType(), 4);
                jos.write(response.getRet(), 5);

                byte[] rawData = response.getData();
                if (rawData != null) {
                    if (rawData.length == 0) {
                        writeEmptySimpleList(jos, 6);
                    } else {
                        jos.write(rawData, 6);
                    }
                } else {
                    TarsServantRequest request = (TarsServantRequest) response.getRequest();
                    if (request == null
                            || response.getRet() != TarsHelper.SERVERSUCCESS
                            || TarsHelper.isPing(request.getFunctionName())) {
                        writeEmptySimpleList(jos, 6);
                    } else {
                        jos.writeHead(TarsStructBase.SIMPLE_LIST, 6);
                        jos.writeHead(TarsStructBase.BYTE, 0);
                        jos.writeHead(TarsStructBase.INT, 0);
                        final int bodyLenPos = out.writerIndex();
                        out.writeInt(0);
                        final int bodyStart = out.writerIndex();
                        encodeResult(jos, response);
                        out.setInt(bodyLenPos, out.writerIndex() - bodyStart);
                    }
                }

                writeStringMap(jos, response.getStatus(), 7);
                String remark = response.getRemark();
                if (response.getRet() != TarsHelper.SERVERSUCCESS || (remark != null && !remark.isEmpty())) {
                    jos.write(remark == null ? "" : remark, 8);
                }
                Map<String, String> context = response.getContext();
                if (context != null && !context.isEmpty()) {
                    jos.write(context, 9);
                }
            } else if (TarsHelper.VERSION2 == version || TarsHelper.VERSION3 == version) {
                jos.write(response.getMessageType(), 3);
                jos.write(response.getRequestId(), 4);
                String servantName = response.getRequest().getServantName();
                jos.write(servantName, 5);
                jos.write(response.getRequest().getFunctionName(), 6);
                jos.write(encodeWupResult(response), 7);
                jos.write(response.getTimeout(), 8);
                if (response.getContext() != null) {
                    jos.write(response.getContext(), 9);
                }
                if (response.getStatus() != null) {
                    jos.write(response.getStatus(), 10);
                }
            } else if (version == TarsHelper.VERSIONJSON) {
                jos.write(response.getRequestId(), 3);
                jos.write(response.getMessageType(), 4);
                jos.write(response.getRet(), 5);
                jos.write(encodeJsonResult(response), 6);
                if (response.getStatus() != null) {
                    jos.write(response.getStatus(), 7);
                }
                if (response.getRet() != TarsHelper.SERVERSUCCESS) {
                    String remark = response.getRemark();
                    jos.write(remark == null ? "" : remark, 8);
                }
            } else {
                response.setRet(TarsHelper.SERVERENCODEERR);
                System.err.println("un supported protocol, ver=" + version);
            }
        } catch (Exception ex) {
            if (response.getRet() == TarsHelper.SERVERSUCCESS) {
                response.setRet(TarsHelper.SERVERENCODEERR);
            }
            logger.log(Level.WARNING, "[tars] failed to encode response", ex);
            if (response.getVersion() == TarsHelper.VERSION) {
                out.writerIndex(startIdx);
                out.writeInt(0);
                jos.write(response.getVersion(), 1);
                jos.write(response.getPacketType(), 2);
                jos.write(response.getRequestId(), 3);
                jos.write(response.getMessageType(), 4);
                jos.write(response.getRet(), 5);
                writeEmptySimpleList(jos, 6);
                writeStringMap(jos, response.getStatus(), 7);
                String remark = response.getRemark();
                jos.write(remark == null ? "" : remark, 8);
            }
        }
        final int dataLength = out.writerIndex() - startIdx;
        if (dataLength > TarsHelper.PACKAGE_MAX_LENGTH || dataLength <= 0) {
            out.writerIndex(startIdx);
            throw new ProtocolException("the length header of the package must be between 0~10M bytes. data length:" + Integer.toHexString(dataLength));
        }
        out.setInt(startIdx, dataLength);
    }

    protected void encodeResult(ByteBuf bytebuf, TarsServantResponse response) {
        if (response.getData() != null) {
            if (response.getData().length > 0) {
                bytebuf.writeBytes(response.getData());
            }
            return;
        }
        TarsServantRequest request = (TarsServantRequest) response.getRequest();
        if (request == null || TarsHelper.isPing(request.getFunctionName())) {
            return;
        }
        TarsOutputStream ajos = new TarsOutputStream(bytebuf);
        ajos.setServerEncoding(charset);
        encodeResult(ajos, response);
    }

    private void encodeResult(TarsOutputStream ajos, TarsServantResponse response) {
        TarsServantRequest request = (TarsServantRequest) response.getRequest();
        if (request == null || response.getRet() != TarsHelper.SERVERSUCCESS || TarsHelper.isPing(request.getFunctionName())) {
            return;
        }
        TarsMethodInfo methodInfo = request.getMethodInfo();
        if (methodInfo == null) {
            Map<String, TarsMethodInfo> methodInfoMap = AnalystManager.getInstance().getMethodMapByName(request.getServantName());
            if (methodInfoMap != null) {
                methodInfo = methodInfoMap.get(request.getFunctionName());
            }
        }
        if (methodInfo == null) {
            return;
        }
        TarsMethodParameterInfo returnInfo = methodInfo.getReturnInfo();
        if (returnInfo != null && returnInfo.getType() != Void.TYPE && response.getResult() != null) {
            try {
                ajos.write(response.getResult(), returnInfo.getOrder());
            } catch (Exception e) {
                System.err.println("server encodec response result:" + response.getResult() + " with ex:" + e);
            }
        }

        List<TarsMethodParameterInfo> parametersList = methodInfo.getParametersList();
        if (parametersList == null || parametersList.isEmpty()) {
            return;
        }
        Object[] methodParameters = request.getMethodParameters();
        if (methodParameters == null) {
            return;
        }
        for (int i = 0, size = parametersList.size(); i < size; i++) {
            TarsMethodParameterInfo parameterInfo = parametersList.get(i);
            if (TarsHelper.isHolder(parameterInfo.getAnnotations())) {
                Object value = methodParameters[parameterInfo.getOrder() - 1];
                if (value != null) {
                    try {
                        Object holderValue = (value instanceof Holder<?>)
                                ? ((Holder<?>) value).value
                                : TarsHelper.getHolderValue(value);
                        if (holderValue != null) {
                            ajos.write(holderValue, parameterInfo.getOrder());
                        }
                    } catch (Exception e) {
                        System.err.println("server encodec response holder:" + value + " with ex:" + e);
                    }
                }
            }
        }
    }

    protected byte[] encodeWupResult(TarsServantResponse response) {
        TarsServantRequest request = (TarsServantRequest) response.getRequest();
        UniAttribute unaOut = new UniAttribute();
        unaOut.setEncodeName(charset);
        if (response.getVersion() == TarsHelper.VERSION3) {
            unaOut.useVersion3();
        } else if (response.getVersion() == TarsHelper.VERSION2) {
            unaOut.setNewDataNull();
        }

        int ret = response.getRet();
        if (ret == TarsHelper.SERVERSUCCESS) {
            TarsMethodInfo methodInfo = request.getMethodInfo();
            if (methodInfo == null) {
                Map<String, TarsMethodInfo> methodInfoMap = AnalystManager.getInstance().getMethodMapByName(request.getServantName());
                if (methodInfoMap != null) {
                    methodInfo = methodInfoMap.get(request.getFunctionName());
                }
            }
            if (methodInfo != null) {
                TarsMethodParameterInfo returnInfo = methodInfo.getReturnInfo();
                if (returnInfo != null && returnInfo.getType() != Void.TYPE && response.getResult() != null) {
                    unaOut.put(TarsHelper.STAMP_STRING, response.getResult());
                }

                List<TarsMethodParameterInfo> parametersList = methodInfo.getParametersList();
                Object[] methodParameters = request.getMethodParameters();
                for (int i = 0, size = parametersList.size(); i < size; i++) {
                    TarsMethodParameterInfo parameterInfo = parametersList.get(i);
                    if (TarsHelper.isHolder(parameterInfo.getAnnotations())) {
                        Object value = methodParameters[parameterInfo.getOrder() - 1];
                        if (value != null) {
                            try {
                                String holderName = TarsHelper.getHolderName(parameterInfo.getAnnotations());
                                if (!StringUtils.isEmpty(holderName)) {
                                    Object holderValue = (value instanceof Holder<?>)
                                            ? ((Holder<?>) value).value
                                            : TarsHelper.getHolderValue(value);
                                    unaOut.put(holderName, holderValue);
                                }
                            } catch (Exception e) {
                                System.err.println("server encodec response holder:" + value + " with ex:" + e);
                            }
                        }
                    }
                }
            }
        }
        return unaOut.encode();
    }

    protected byte[] encodeJsonResult(TarsServantResponse response) {
        TarsServantRequest request = (TarsServantRequest) response.getRequest();
        if (TarsHelper.isPing(request.getFunctionName())) {
            return EMPTY_BYTES;
        }
        JsonObject object = new JsonObject();
        int ret = response.getRet();
        if (ret == TarsHelper.SERVERSUCCESS) {
            TarsMethodInfo methodInfo = request.getMethodInfo();
            if (methodInfo == null) {
                Map<String, TarsMethodInfo> methodInfoMap = AnalystManager.getInstance().getMethodMapByName(request.getServantName());
                if (methodInfoMap != null) {
                    methodInfo = methodInfoMap.get(request.getFunctionName());
                }
            }
            if (methodInfo != null) {
                TarsMethodParameterInfo returnInfo = methodInfo.getReturnInfo();
                if (returnInfo != null && returnInfo.getType() != Void.TYPE && response.getResult() != null) {
                    try {
                        JsonElement jsonElement = JsonProvider.toJsonTree(response.getResult());
                        object.add("tars_ret", jsonElement);
                    } catch (Exception e) {
                        System.err.println("server encode json ret :" + response.getResult() + ", with ex:" + e);
                    }
                }
                List<TarsMethodParameterInfo> parametersList = methodInfo.getParametersList();
                Object[] methodParameters = request.getMethodParameters();
                for (int i = 0, size = parametersList.size(); i < size; i++) {
                    TarsMethodParameterInfo parameterInfo = parametersList.get(i);
                    if (TarsHelper.isHolder(parameterInfo.getAnnotations())) {
                        Object value = methodParameters[parameterInfo.getOrder() - 1];
                        if (value != null) {
                            try {
                                Object holderValue = (value instanceof Holder<?>)
                                        ? ((Holder<?>) value).value
                                        : TarsHelper.getHolderValue(value);
                                JsonElement jsonElement = JsonProvider.toJsonTree(holderValue);
                                object.add(parameterInfo.getName(), jsonElement);
                            } catch (Exception e) {
                                System.err.println("server encode json holder :" + value + ", with ex:" + e);
                            }
                        }
                    }
                }
            }
        }
        String result = object.toString();
        return result.getBytes(charset);
    }

}




