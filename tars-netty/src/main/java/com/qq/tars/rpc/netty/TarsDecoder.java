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

import com.qq.tars.client.rpc.ProtocolException;
import com.qq.tars.client.rpc.Request;
import com.qq.tars.client.rpc.Response;
import com.qq.tars.client.rpc.TicketFeature;
import com.qq.tars.common.util.Constants;
import com.qq.tars.protocol.tars.TarsInputStream;
import com.qq.tars.protocol.tars.TarsStructBase;
import com.qq.tars.protocol.tars.exc.TarsDecodeException;
import com.qq.tars.protocol.util.TarsHelper;
import com.qq.tars.rpc.protocol.Codec;
import com.qq.tars.rpc.protocol.ServantResponse;
import com.qq.tars.rpc.protocol.tars.TarsBodyReader;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.rpc.protocol.tars.TarsServantResponse;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.ByteToMessageDecoder;

import java.io.IOException;
import java.nio.charset.Charset;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

public class TarsDecoder extends ByteToMessageDecoder implements Codec {
    private static final Logger logger = Logger.getLogger(TarsDecoder.class.getName());
    private static final byte[] EMPTY_BYTES = new byte[0];

    private final boolean isServer;
    private final boolean rawMode;
    public Charset charsetName = Constants.DEFAULT_CHARSET;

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
            int timeout = jis.read(0, 8, false);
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
            } else if (!TarsHelper.isPing(methodName)) {
                if (version == TarsHelper.VERSION) {
                    if (bodySlice != null && bodySlice.isReadable()) {
                        request.setBodyBuffer(bodySlice.retainedSlice());
                    }
                } else if (version == TarsHelper.VERSION2
                        || version == TarsHelper.VERSION3
                        || version == TarsHelper.VERSIONJSON) {
                    request.setData(copySliceToBytes(bodySlice));
                } else {
                    request.setRet(TarsHelper.SERVERDECODEERR);
                    logger.warning("[Decoder][server] unsupported protocol version=" + version);
                }
            }
            if (logger.isLoggable(Level.FINE)) {
                logger.log(Level.FINE, "[Decoder][server] decode request is {0}", request);
            }
        } catch (Exception e) {
            request.releaseBody();
            logger.log(Level.WARNING, "[Decoder][server] decode request failed", e);
            request.setRet(TarsHelper.SERVERDECODEERR);
        } finally {
            request.setInputStream(null);
        }
        return request;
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
        if (request == null) {
            decodeRawResponseBody(response);
            return;
        }
        if (request.isAsync()) {
            decodeRawResponseBody(response);
            return;
        }
        TarsBodyReader<?> bodyReader = request.getBodyReader();
        if (bodyReader == null) {
            if (TarsHelper.isPing(request.getFunctionName())) {
                TarsInputStream is = response.getInputStream();
                is.readBytesSlice(6, false);
                decodeResponseTrailer(response, is);
            } else {
                decodeRawResponseBody(response);
            }
            return;
        }
        TarsInputStream is = response.getInputStream();
        ByteBuf bodySlice = is.readBytesSlice(6, false);
        TarsInputStream jis = TarsInputStream.fromSlice(bodySlice);
        jis.setServerEncoding(charsetName);
        try {
            response.setResult(bodyReader.readFrom(jis));
        } catch (Throwable t) {
            response.setCause(t);
        }
        decodeResponseTrailer(response, is);
    }

    @Override
    public void encode(Channel channel, ByteBuf channelBuffer, Object message) throws IOException {
    }

    @Override
    public Object decode(Channel channel, ByteBuf buffer) throws IOException {
        return null;
    }

    @Override
    public String getProtocol() {
        return Constants.TARS_PROTOCOL;
    }

    @Override
    public Charset getCharset() {
        return this.charsetName;
    }
}
