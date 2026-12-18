package com.tars.tup.tars;

public class TarsOutputStream extends com.qq.tars.protocol.tars.TarsOutputStream {
    public TarsOutputStream() {}
    public TarsOutputStream(int capacity) { super(capacity); }
    TarsOutputStream(com.qq.tars.protocol.tars.TarsOutputStream source) { super(source); }
}
