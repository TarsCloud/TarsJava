package com.qq.tars.android;

/** An RPC failure. A server error code is distinct from an IDL return value. */
public final class TarsRpcException extends RuntimeException {
    private final int serverCode;

    TarsRpcException(String message, Throwable cause) {
        super(message, cause);
        serverCode = 0;
    }

    TarsRpcException(int code, String description) {
        super("TARS server error " + code + (description == null ? "" : ": " + description));
        serverCode = code;
    }

    /** Zero for local transport or protocol failures. */
    public int getServerCode() { return serverCode; }
}
