package com.tars.tup.tars;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** The unmodified legacy shape deliberately omits the generated newInit factory. */
public class AndroidBridgeTest {
    public static final class Message extends TarsStruct {
        int id;
        public void writeTo(TarsOutputStream out) { out.write(id, 0); }
        public void readFrom(TarsInputStream in) { id = in.read(0, 0, true); }
    }

    @Test
    public void nestedLegacyStructSharesCanonicalCursor() {
        Message msg = new Message();
        msg.id = -300;
        com.qq.tars.protocol.tars.TarsOutputStream out = new com.qq.tars.protocol.tars.TarsOutputStream();
        out.write(msg, 1);
        out.write(42, 2);
        com.qq.tars.protocol.tars.TarsInputStream in =
                new com.qq.tars.protocol.tars.TarsInputStream(out.toByteArray());
        Message copy = (Message) in.read(new Message(), 1, true);
        assertEquals(msg.id, copy.id);
        assertEquals(42, in.read(0, 2, true));
    }

    @Test
    public void legacyStreamsRoundTrip() {
        Message original = new Message();
        original.id = 12345;
        TarsOutputStream out = new TarsOutputStream();
        original.writeTo(out);
        Message copy = new Message();
        copy.readFrom(new TarsInputStream(out.toByteArray()));
        assertEquals(original.id, copy.id);
    }
}
