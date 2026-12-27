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
import com.qq.tars.common.util.Constants;
import com.qq.tars.protocol.tars.TarsOutputStream;
import com.qq.tars.protocol.tars.TarsStructBase;
import com.qq.tars.protocol.util.TarsHelper;
import com.qq.tars.rpc.protocol.tars.TarsBodyWriter;
import com.qq.tars.rpc.protocol.tars.TarsPacketHeader;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.rpc.protocol.tars.TarsServantResponse;
import com.qq.tars.rpc.protocol.tup.UniAttribute;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufAllocator;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.MessageToByteEncoder;

import java.nio.charset.Charset;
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

    private static void writeBodyWriter(TarsOutputStream os, ByteBuf out, TarsBodyWriter writer, int tag) {
        os.writeHead(TarsStructBase.SIMPLE_LIST, tag);
        os.writeHead(TarsStructBase.BYTE, 0);
        os.writeHead(TarsStructBase.INT, 0);
        final int bodyLenPos = out.writerIndex();
        out.writeInt(0);
        final int bodyStart = out.writerIndex();
        writer.writeTo(os);
        out.setInt(bodyLenPos, out.writerIndex() - bodyStart);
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
            TarsPacketHeader.writeRequest(os, request.getVersion(), request.getPacketType(),
                    request.getMessageType(), request.getRequestId(), request.getServantName(), request.getFunctionName());

            TarsBodyWriter bodyWriter = request.getBodyWriter();
            if (bodyWriter != null) {
                writeBodyWriter(os, out, bodyWriter, 7);
            } else {
                byte[] rawData = request.getData();
                if (rawData == null || rawData.length == 0) {
                    writeEmptySimpleList(os, 7);
                } else {
                    os.write(rawData, 7);
                }
            }

            TarsPacketHeader.writeTrailer(os, request.getTimeout(), request.getContext(), request.getStatus());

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
                    TarsBodyWriter bodyWriter = response.getBodyWriter();
                    if (bodyWriter != null && response.getRet() == TarsHelper.SERVERSUCCESS) {
                        writeBodyWriter(jos, out, bodyWriter, 6);
                    } else {
                        writeEmptySimpleList(jos, 6);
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
                String servantName = response.getRequest() != null ? response.getRequest().getServantName() : "";
                String functionName = response.getRequest() != null ? response.getRequest().getFunctionName() : "";
                jos.write(servantName != null ? servantName : "", 5);
                jos.write(functionName != null ? functionName : "", 6);
                byte[] tupData = response.getData();
                if (tupData == null) {
                    tupData = encodeEmptyTup(version);
                }
                jos.write(tupData, 7);
                jos.write(response.getTimeout(), 8);
                writeStringMap(jos, response.getContext(), 9);
                Map<String, String> status = response.getStatus();
                if (response.getRet() != TarsHelper.SERVERSUCCESS) {
                    status = status == null ? new java.util.HashMap<>() : new java.util.HashMap<>(status);
                    status.put("STATUS_RESULT_CODE", Integer.toString(response.getRet()));
                    if (response.getRemark() != null) {
                        status.put("STATUS_RESULT_DESC", response.getRemark());
                    }
                }
                writeStringMap(jos, status, 10);
            } else if (version == TarsHelper.VERSIONJSON) {
                jos.write(response.getRequestId(), 3);
                jos.write(response.getMessageType(), 4);
                jos.write(response.getRet(), 5);
                byte[] jsonData = response.getData();
                jos.write(jsonData != null ? jsonData : EMPTY_BYTES, 6);
                if (response.getStatus() != null) {
                    jos.write(response.getStatus(), 7);
                }
                if (response.getRet() != TarsHelper.SERVERSUCCESS) {
                    String remark = response.getRemark();
                    jos.write(remark == null ? "" : remark, 8);
                }
            } else {
                response.setRet(TarsHelper.SERVERENCODEERR);
                logger.warning("[tars] unsupported protocol, ver=" + version);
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

    private byte[] encodeEmptyTup(short version) {
        UniAttribute unaOut = new UniAttribute();
        unaOut.setEncodeName(charset);
        if (version == TarsHelper.VERSION3) {
            unaOut.useVersion3();
        } else {
            unaOut.setNewDataNull();
        }
        return unaOut.encode();
    }
}
