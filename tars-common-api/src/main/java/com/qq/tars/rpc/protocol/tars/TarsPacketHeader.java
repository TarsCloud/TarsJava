package com.qq.tars.rpc.protocol.tars;

import com.qq.tars.protocol.tars.TarsInputStream;
import com.qq.tars.protocol.tars.TarsOutputStream;
import java.util.Map;

/** Shared by the Netty pipeline and the portable client. Body storage remains transport-specific. */
public final class TarsPacketHeader {
    public static final int LENGTH_BYTES = 4;
    public static final int MAX_LENGTH = 10 * 1024 * 1024;
    public static final short VERSION = 1;
    public static final byte NORMAL = 0;
    public static final byte ONEWAY = 1;

    private TarsPacketHeader() {}

    public static void writeRequest(TarsOutputStream out, short version, byte packetType,
                                    int messageType, int id, String servant, String function) {
        out.write(version, 1);
        out.write(packetType, 2);
        out.write(messageType, 3);
        out.write(id, 4);
        out.write(servant == null ? "" : servant, 5);
        out.write(function == null ? "" : function, 6);
    }

    public static void writeTrailer(TarsOutputStream out, int timeout, Map<String, String> context,
                                    Map<String, String> status) {
        out.write(timeout, 8);
        out.write(context, 9);
        out.write(status, 10);
    }

    public interface Response {
        void setVersion(short version);
        void setPacketType(byte type);
        void setRequestId(int id);
        void setMessageType(int type);
        void setRet(int code);
    }

    public static void readResponse(TarsInputStream in, Response response) {
        response.setVersion(in.read((short) 0, 1, true));
        response.setPacketType(in.read((byte) 0, 2, true));
        response.setRequestId(in.read(0, 3, true));
        response.setMessageType(in.read(0, 4, true));
        response.setRet(in.read(0, 5, true));
    }
}
