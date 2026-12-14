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

import com.google.gson.JsonObject;
import com.qq.tars.client.rpc.ProtocolException;
import com.qq.tars.client.rpc.Request;
import com.qq.tars.client.rpc.Response;
import com.qq.tars.client.rpc.TicketFeature;
import com.qq.tars.common.support.ClassLoaderManager;
import com.qq.tars.common.support.Holder;
import com.qq.tars.common.util.CollectionUtils;
import com.qq.tars.common.util.Constants;
import com.qq.tars.common.util.JsonProvider;
import com.qq.tars.protocol.tars.TarsInputStream;
import com.qq.tars.protocol.tars.TarsStructBase;
import com.qq.tars.protocol.tars.exc.TarsDecodeException;
import com.qq.tars.protocol.tars.support.TarsMethodInfo;
import com.qq.tars.protocol.tars.support.TarsMethodParameterInfo;
import com.qq.tars.protocol.util.TarsHelper;
import com.qq.tars.protocol.util.TarsUtil;
import com.qq.tars.rpc.protocol.Codec;
import com.qq.tars.rpc.protocol.ServantResponse;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.rpc.protocol.tars.TarsServantResponse;
import com.qq.tars.rpc.protocol.tars.support.AnalystManager;
import com.qq.tars.rpc.protocol.tup.UniAttribute;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.ByteToMessageDecoder;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

public class TarsDecoder extends ByteToMessageDecoder implements Codec {
    private static final Logger logger = Logger.getLogger(TarsDecoder.class.getName());
    private boolean isServer = false;
    private boolean rawMode = false;

    public TarsDecoder(Charset charsetName, boolean isServer, boolean rawMode) {
        this.charsetName = charsetName != null ? charsetName : Constants.DEFAULT_CHARSET;
        this.isServer = isServer;
        this.rawMode = rawMode;
        setCumulator(COMPOSITE_CUMULATOR);
    }

    public TarsDecoder(Charset charsetName, boolean isServer) {
        this(charsetName, isServer, false);
    }

    public TarsDecoder(Charset charsetName) {
        this(charsetName, false, false);
    }

    public Charset charsetName = Constants.DEFAULT_CHARSET;

    @Override
    protected void decode(ChannelHandlerContext channelHandlerContext, ByteBuf byteBuf, List<Object> list) throws Exception {
        do {
            int saveReaderIndex = byteBuf.readerIndex();

            Object msg = isServer ? decodeRequest(byteBuf) : decodeResponse(byteBuf);
            if (msg == null) {
                byteBuf.readerIndex(saveReaderIndex);
                break;
            }
            if (saveReaderIndex == byteBuf.readerIndex()) {
                throw new IOException("Decode without read data.");
            }
            list.add(msg);
        } while (byteBuf.isReadable());
    }

    private static final byte[] EMPTY_BYTES = new byte[0];

    private static byte[] copySliceToBytes(ByteBuf slice) {
        if (slice == null || !slice.isReadable()) {
            return EMPTY_BYTES;
        }
        byte[] bytes = new byte[slice.readableBytes()];
        slice.getBytes(slice.readerIndex(), bytes);
        return bytes;
    }

    private static Map<String, String> readOptionalStringMap(TarsInputStream is, int tag) {
        if (!is.skipToTag(tag)) {
            return Collections.emptyMap();
        }
        ByteBuf bs = is.getBs();
        if (bs.readableBytes() < 1) {
            throw new TarsDecodeException("buffer underflow while reading head.");
        }
        byte b = bs.readByte();
        byte type = (byte) (b & 15);
        int fieldTag = (b & 0xf0) >>> 4;
        if (fieldTag == 15) {
            if (bs.readableBytes() < 1) {
                throw new TarsDecodeException("buffer underflow while reading extended tag.");
            }
            bs.readByte();
        }
        if (type != TarsStructBase.MAP) {
            throw new TarsDecodeException("type mismatch.");
        }
        int size = is.read(0, 0, true);
        if (size < 0 || size > bs.readableBytes()) {
            throw new TarsDecodeException("size invalid: " + size);
        }
        if (size == 0) {
            return Collections.emptyMap();
        }
        HashMap<String, String> mr = new HashMap<>((int) (size / 0.75f) + 1);
        for (int i = 0; i < size; ++i) {
            String k = is.readString(0, true);
            String v = is.readString(1, true);
            mr.put(k, v);
        }
        return mr;
    }

    private Charset resolveCharset(String name) {
        if (name == null || name.isEmpty() || name.equals(this.charsetName.name())) {
            return this.charsetName;
        }
        if ("UTF-8".equalsIgnoreCase(name)) {
            return StandardCharsets.UTF_8;
        }
        return Charset.forName(name);
    }

    public Request decodeRequest(ByteBuf buffer) throws ProtocolException {
        if (buffer.readableBytes() < TarsHelper.HEAD_SIZE) {
            return null;
        }
        int totalLength = buffer.getInt(buffer.readerIndex());
        int length = totalLength - TarsHelper.HEAD_SIZE;
        if (length > TarsHelper.PACKAGE_MAX_LENGTH || length <= 0) {
            buffer.skipBytes(TarsHelper.HEAD_SIZE);
            throw new ProtocolException("the length header of the package must be between 0~10M bytes. data length:" + Integer.toHexString(length));
        }
        if (buffer.readableBytes() < totalLength) {
            return null;
        }
        buffer.skipBytes(TarsHelper.HEAD_SIZE);
        ByteBuf frameSlice = buffer.readSlice(length);
        TarsInputStream jis = TarsInputStream.fromSlice(frameSlice);
        jis.setServerEncoding(charsetName);
        TarsServantRequest request = new TarsServantRequest(0);
        try {
            short version = jis.read((short) 0, 1, true);
            byte packetType = jis.read((byte) 0, 2, true);
            int messageType = jis.read(0, 3, true);
            int requestId = jis.read(0, 4, true);
            String servantName = jis.readString(5, false);
            String methodName = jis.readString(6, true);
            ByteBuf bodySlice = jis.readBytesSlice(7, false);
            int timeout = jis.read(0, 8, false);//超时时间
            Map<String, String> context = readOptionalStringMap(jis, 9);
            Map<String, String> status = readOptionalStringMap(jis, 10);
            request.setVersion(version);
            request.setPacketType(packetType);
            request.setMessageType(messageType);
            request.setRequestId(requestId);
            request.setServantName(servantName != null ? servantName : "");
            request.setFunctionName(methodName);
            request.setTimeout(timeout);
            request.setContext(context);
            request.setStatus(status);
            request.setCharsetName(charsetName.name());
            if (rawMode) {
                request.setData(copySliceToBytes(bodySlice));
            } else {
                decodeRequestBody(request, bodySlice, frameSlice);
            }
            if (logger.isLoggable(Level.FINE)) {
                logger.log(Level.FINE, "[Decoder][server] decode request is {0}", request);
            }
        } catch (Exception e) {
            logger.log(Level.WARNING, "[Decoder][server] decode request failed", e);
            request.setRet(TarsHelper.SERVERDECODEERR);
        } finally {
            // Never retain a borrowed Netty ByteBuf slice on the request past decode().
            request.setInputStream(null);
        }
        return request;
    }

    /***
     * Decode request parameters from {@code request.getData()} (legacy entry point).
     *
     * @param req decoded request envelope
     */
    public void decodeRequestBody(Request req) {
        TarsServantRequest request = (TarsServantRequest) req;
        byte[] data = request.getData();
        ByteBuf bodySlice = (data != null && data.length > 0) ? Unpooled.wrappedBuffer(data) : Unpooled.EMPTY_BUFFER;
        decodeRequestBody(request, bodySlice, null);
    }

    private void decodeRequestBody(TarsServantRequest request, ByteBuf bodySlice, ByteBuf frameSlice) {
        if (request.getRet() != TarsHelper.SERVERSUCCESS) {
            return;
        }
        if (TarsHelper.isPing(request.getFunctionName())) {
            return;
        }

        Thread currentThread = Thread.currentThread();
        ClassLoader oldClassLoader = currentThread.getContextClassLoader();
        ClassLoader protocolClassLoader = resolveProtocolClassLoader();
        boolean switchedClassLoader = protocolClassLoader != null && protocolClassLoader != oldClassLoader;
        try {
            if (switchedClassLoader) {
                currentThread.setContextClassLoader(protocolClassLoader);
            }
            String methodName = request.getFunctionName();

            String servantName = request.getServantName();
            Map<String, TarsMethodInfo> methodInfoMap = AnalystManager.getInstance().getMethodMapByName(servantName);

            if (methodInfoMap == null || methodInfoMap.isEmpty()) {
                request.setRet(TarsHelper.SERVERNOSERVANTERR);
                throw new ProtocolException("no found methodInfo, the context[ROOT], serviceName[" + servantName + "], methodName[" + methodName + "]");
            }
            TarsMethodInfo methodInfo = methodInfoMap.get(methodName);
            if (methodInfo == null) {
                request.setRet(TarsHelper.SERVERNOFUNCERR);
                throw new ProtocolException("no found methodInfo, the context[ROOT], serviceName[" + servantName + "], methodName[" + methodName + "]");
            }
            request.setMethodInfo(methodInfo);
            List<TarsMethodParameterInfo> parametersList = methodInfo.getParametersList();
            if (CollectionUtils.isNotEmpty(parametersList)) {
                Object[] parameters = null;
                if (TarsHelper.VERSION == request.getVersion()) {//request
                    parameters = decodeRequestBody(bodySlice, methodInfo);
                } else if (TarsHelper.VERSION2 == request.getVersion() || TarsHelper.VERSION3 == request.getVersion()) {
                    byte[] data = copySliceToBytes(bodySlice);
                    request.setData(data);
                    parameters = decodeRequestWupBody(data, request.getVersion(), request.getCharsetName(), methodInfo);
                } else if (TarsHelper.VERSIONJSON == request.getVersion()) {
                    parameters = decodeRequestJsonBody(bodySlice, request.getCharsetName(), methodInfo);
                } else {
                    request.setRet(TarsHelper.SERVERDECODEERR);
                    System.err.println("un supported protocol, ver=" + request.getVersion());
                }
                request.setMethodParameters(parameters);
            }
        } catch (Throwable ex) {
            ex.printStackTrace();
            if (request.getRet() == TarsHelper.SERVERSUCCESS) {
                request.setRet(TarsHelper.SERVERDECODEERR);
            }
            if (frameSlice != null && logger.isLoggable(Level.FINE)) {
                byte[] dump = new byte[frameSlice.writerIndex()];
                frameSlice.getBytes(0, dump);
                logger.fine(TarsUtil.getHexdump(dump));
            }
        } finally {
            if (switchedClassLoader) {
                currentThread.setContextClassLoader(oldClassLoader);
            }
        }
    }

    protected Object[] decodeRequestBody(byte[] data, TarsMethodInfo methodInfo) throws Exception {
        return decodeRequestBody(data != null ? Unpooled.wrappedBuffer(data) : Unpooled.EMPTY_BUFFER, methodInfo);
    }

    protected Object[] decodeRequestBody(ByteBuf bodySlice, TarsMethodInfo methodInfo) throws Exception {
        TarsInputStream jis = TarsInputStream.fromSlice(bodySlice);
        List<TarsMethodParameterInfo> parametersList = methodInfo.getParametersList();
        int size = parametersList.size();
        Object[] parameters = new Object[size];
        jis.setServerEncoding(charsetName);//set decode charset name
        for (int i = 0; i < size; i++) {
            TarsMethodParameterInfo parameterInfo = parametersList.get(i);
            Object value = jis.read(parameterInfo.getStamp(), parameterInfo.getOrder(), false);
            if (TarsHelper.isHolder(parameterInfo.getAnnotations())) {
                parameters[i] = new Holder<>(value);
            } else {
                parameters[i] = value;
            }
        }
        return parameters;
    }

    public Response decodeResponse(ByteBuf channelBuffer) throws ProtocolException {
        if (channelBuffer.readableBytes() < TarsHelper.HEAD_SIZE) {
            return null;
        }
        int totalLength = channelBuffer.getInt(channelBuffer.readerIndex());
        int length = totalLength - TarsHelper.HEAD_SIZE;

        if (length > TarsHelper.PACKAGE_MAX_LENGTH || length <= 0) {
            channelBuffer.skipBytes(TarsHelper.HEAD_SIZE);
            throw new ProtocolException("the length header of the package must be between 0~10M bytes. data length:"
                    + Integer.toHexString(length));
        }
        if (channelBuffer.readableBytes() < totalLength) {
            return null;
        }
        channelBuffer.skipBytes(TarsHelper.HEAD_SIZE);
        ByteBuf frameSlice = channelBuffer.readSlice(length);
        TarsServantResponse response = new TarsServantResponse();
        response.setCharsetName(charsetName);
        TarsInputStream is = TarsInputStream.fromSlice(frameSlice);
        is.setServerEncoding(charsetName);
        try {
            response.setVersion(is.read((short) 0, 1, true));
            response.setPacketType(is.read((byte) 0, 2, true));
            response.setRequestId(is.read(0, 3, true));
            response.setMessageType(is.read(0, 4, true));
            response.setRet(is.read(0, 5, true));
            response.setInputStream(is);
            if (rawMode || response.getRequestId() == 0) {
                decodeRawResponseBody(response);
                return response;
            }
            if (response.getRet() == TarsHelper.SERVERSUCCESS) {
                decodeResponseBody(response);
                return response;
            } else {
                decodeRawResponseBody(response);
                return response;
            }
        } catch (ProtocolException e) {
            throw e;
        } catch (Exception e) {
            throw new ProtocolException("failed to decode tars response", e);
        } finally {
            // Never retain a borrowed Netty ByteBuf slice on the response past decode().
            response.setInputStream(null);
        }
    }

    private void decodeRawResponseBody(TarsServantResponse response) {
        TarsInputStream is = response.getInputStream();
        ByteBuf bodySlice = is.readBytesSlice(6, false);
        response.setData(copySliceToBytes(bodySlice));
        decodeResponseTrailer(response, is);
    }

    private void decodeResponseTrailer(TarsServantResponse response, TarsInputStream is) {
        response.setStatus(readOptionalStringMap(is, 7));
        String desc = is.readString(8, false);
        if (desc != null && !desc.isEmpty()) {
            response.setRemark(desc);
        }
        response.setContext(readOptionalStringMap(is, 9));
    }

    public void decodeResponseBody(ServantResponse resp) throws ProtocolException {
        TarsServantResponse response = (TarsServantResponse) resp;
        TicketFeature ticketFeature = TicketFeature.getFeature(resp.getRequestId());
        if (ticketFeature == null) {
            decodeRawResponseBody(response);
            return;
        }
        TarsServantRequest request = (TarsServantRequest) ticketFeature.getRequest();
        if (request == null || request.getMethodInfo() == null) {
            decodeRawResponseBody(response);
            return;
        }
        if (request.isAsync()) {
            decodeRawResponseBody(response);
            return;
        }
        TarsInputStream is = response.getInputStream();
        ByteBuf bodySlice = is.readBytesSlice(6, false);

        TarsMethodInfo methodInfo = request.getMethodInfo();
        TarsMethodParameterInfo returnInfo = methodInfo.getReturnInfo();

        TarsInputStream jis = TarsInputStream.fromSlice(bodySlice);
        jis.setServerEncoding(charsetName);
        try {
            if (returnInfo != null && Void.TYPE != returnInfo.getType()) {
                response.setResult(jis.read(returnInfo.getStamp(), returnInfo.getOrder(), true));
            }
            List<TarsMethodParameterInfo> list = methodInfo.getParametersList();
            if (list != null && !list.isEmpty()) {
                Object[] methodParameters = request.getMethodParameters();
                for (int i = 0, size = list.size(); i < size; i++) {
                    TarsMethodParameterInfo info = list.get(i);
                    if (!TarsHelper.isHolder(info.getAnnotations())) {
                        continue;
                    }
                    Object holderValue = jis.read(info.getStamp(), info.getOrder(), true);
                    Object holderObj = methodParameters[info.getOrder() - 1];
                    if (holderObj instanceof Holder<?>) {
                        @SuppressWarnings("unchecked")
                        Holder<Object> holder = (Holder<Object>) holderObj;
                        holder.value = holderValue;
                    } else {
                        TarsHelper.setHolderValue(holderObj, holderValue);
                    }
                }
            }
        } catch (ProtocolException e) {
            throw e;
        } catch (Exception e) {
            throw new ProtocolException(e);
        }
        decodeResponseTrailer(response, is);
    }

    protected Object[] decodeResponseBody(byte[] data, TarsMethodInfo methodInfo) throws Exception {
        return decodeResponseBody(data != null ? Unpooled.wrappedBuffer(data) : Unpooled.EMPTY_BUFFER, methodInfo);
    }

    protected Object[] decodeResponseBody(ByteBuf bodySlice, TarsMethodInfo methodInfo) throws Exception {
        TarsMethodParameterInfo returnInfo = methodInfo.getReturnInfo();
        List<Object> values = new ArrayList<Object>();
        TarsInputStream jis = TarsInputStream.fromSlice(bodySlice);
        jis.setServerEncoding(charsetName);

        if (returnInfo != null && Void.TYPE != returnInfo.getType()) {
            values.add(jis.read(returnInfo.getStamp(), returnInfo.getOrder(), true));
        }
        List<TarsMethodParameterInfo> list = methodInfo.getParametersList();
        for (int i = 0, size = list.size(); i < size; i++) {
            TarsMethodParameterInfo info = list.get(i);
            if (!TarsHelper.isHolder(info.getAnnotations())) {
                continue;
            }
            try {
                values.add(jis.read(info.getStamp(), info.getOrder(), true));
            } catch (Exception e) {
                throw new ProtocolException(e);
            }
        }
        return values.toArray();
    }

    protected ClassLoader resolveProtocolClassLoader() {
        ClassLoader classLoader = ClassLoaderManager.getInstance().getClassLoader("");
        if (classLoader == null) {
            classLoader = Thread.currentThread().getContextClassLoader();
        }
        return classLoader;
    }

    @Override
    public void encode(Channel channel, ByteBuf channelBuffer, Object message) throws IOException {

    }

    @Override
    public Object decode(Channel channel, ByteBuf buffer) throws IOException {
        return null;
    }

    public String getProtocol() {
        return Constants.TARS_PROTOCOL;
    }

    @Override
    public Charset getCharset() {
        return this.charsetName;
    }

    protected Object[] decodeRequestWupBody(byte[] data, int version, String charset,
                                            TarsMethodInfo methodInfo) throws Exception {
        //wup request
        UniAttribute unaIn = new UniAttribute();
        unaIn.setEncodeName(charsetName);

        if (version == TarsHelper.VERSION2) {
            unaIn.decodeVersion2(data);
        } else if (version == TarsHelper.VERSION3) {
            unaIn.decodeVersion3(data);
        }

        List<TarsMethodParameterInfo> parametersList = methodInfo.getParametersList();
        Object[] parameters = new Object[parametersList.size()];

        int i = 0;
        Object value = null;
        for (TarsMethodParameterInfo parameterInfo : parametersList) {
            if (TarsHelper.isHolder(parameterInfo.getAnnotations())) {
                String holderName = TarsHelper.getHolderName(parameterInfo.getAnnotations());
                if (unaIn.containsKey(holderName)) {
                    value = new Holder<>(unaIn.getByClass(holderName, parameterInfo.getStamp()));
                } else {
                    // new a response
                    value = new Holder<>(TarsHelper.getNewParameterStamp(parameterInfo.getType()));
                }
            } else {
                value = unaIn.getByClass(parameterInfo.getName(), parameterInfo.getStamp());
            }
            parameters[i++] = value;
        }

        return parameters;
    }

    protected Object[] decodeRequestJsonBody(byte[] data, String charset,
                                             TarsMethodInfo methodInfo) throws Exception {
        return decodeRequestJsonBody(data != null ? Unpooled.wrappedBuffer(data) : Unpooled.EMPTY_BUFFER, charset, methodInfo);
    }

    protected Object[] decodeRequestJsonBody(ByteBuf bodySlice, String charset,
                                             TarsMethodInfo methodInfo) throws Exception {
        // 解析json串
        String json = (bodySlice != null && bodySlice.isReadable())
                ? bodySlice.toString(resolveCharset(charset))
                : "{}";
        JsonObject jsonObject = JsonProvider.fromJson(json, JsonObject.class);

        // 按字段反序列化
        int i = 0;
        Object value = null;

        List<TarsMethodParameterInfo> parametersList = methodInfo.getParametersList();
        Object[] parameters = new Object[parametersList.size()];

        for (TarsMethodParameterInfo parameterInfo : parametersList) {
            if (TarsHelper.isHolder(parameterInfo.getAnnotations())) {
                if (jsonObject.has(parameterInfo.getName())) {
                    String reqStr = jsonObject.get(parameterInfo.getName()).toString();
                    // System.out.println("holder has " + parameterInfo.getName() + ", str: " + reqStr);
                    value = new Holder<>(JsonProvider.fromJson(reqStr, parameterInfo.getStamp().getClass()));
                } else {
                    // System.out.println("holder has no " + parameterInfo.getName());
                    // new response, can not use cache
                    value = new Holder<>(TarsHelper.getNewParameterStamp(parameterInfo.getType()));
                }
            } else {
                if (jsonObject.has(parameterInfo.getName())) {
                    String reqStr = jsonObject.get(parameterInfo.getName()).toString();
                    // System.out.println("request has " + parameterInfo.getName() + ", str: " + reqStr);
                    value = JsonProvider.fromJson(reqStr, parameterInfo.getType());
                } else {
                    System.out.println("request has no " + parameterInfo.getName() + ", exception.");
                    throw new ProtocolException("no found parameter, the context[ROOT], "
                            + "serviceName[" + methodInfo.getServiceName()
                            + "], methodName[" + methodInfo.getMethodName()
                            + "], parameter[" + parameterInfo.getName() + "]");
                }
            }
            parameters[i++] = value;
        }

        return parameters;
    }

}
