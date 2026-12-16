package com.tars.tup.tars;

import com.qq.tars.protocol.tars.TarsStructBase;
import com.qq.tars.protocol.tars.exc.TarsDecodeException;

/** Source compatibility for the default tars2android bindings. */
public abstract class TarsStruct extends TarsStructBase {
    public abstract void readFrom(TarsInputStream in);
    public abstract void writeTo(TarsOutputStream out);

    @Override
    public final void readFrom(com.qq.tars.protocol.tars.TarsInputStream in) {
        readFrom(in instanceof TarsInputStream ? (TarsInputStream) in : new TarsInputStream(in));
    }

    @Override
    public final void writeTo(com.qq.tars.protocol.tars.TarsOutputStream out) {
        writeTo(out instanceof TarsOutputStream ? (TarsOutputStream) out : new TarsOutputStream(out));
    }

    @Override
    public TarsStruct newInit() {
        // Older tars2android bindings do not generate a factory.
        try {
            return getClass().getConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new TarsDecodeException("Missing public default constructor: " + getClass().getName());
        }
    }
}
