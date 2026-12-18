package com.tars.tup.tars;

public class TarsInputStream extends com.qq.tars.protocol.tars.TarsInputStream {
    public TarsInputStream() {}
    public TarsInputStream(byte[] data) { super(data); }
    public TarsInputStream(byte[] data, int offset) { super(data, offset); }
    TarsInputStream(com.qq.tars.protocol.tars.TarsInputStream source) { super(source); }
}
