package com.qq.tars.protocol.tars;

import com.qq.tars.protocol.tars.exc.TarsDecodeException;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class CodecContainersTest {
    @Test
    public void nestedMapAndUnknownFields() {
        Map<String, List<Integer>> data = Collections.singletonMap("中文", Arrays.asList(0, -1, 65536));
        TarsOutputStream out = new TarsOutputStream();
        out.write(data, 0);
        out.write(data, 15);
        out.write(new byte[] {0, -1}, 255);
        TarsInputStream in = new TarsInputStream(out.toByteArray());
        assertEquals(data, in.readMap(Collections.singletonMap("", Collections.singletonList(0)), 15, true));
        assertArrayEquals(new byte[] {0, -1}, in.read((byte[]) null, 255, true));
    }

    @Test
    public void truncatedSimpleListFails() {
        TarsInputStream in = new TarsInputStream(new byte[]{13, 0, 0, 3, 1});
        assertThrows(TarsDecodeException.class, () -> in.read((byte[]) null, 0, true));
    }

    @Test
    public void newBufferResetsPosition() {
        TarsInputStream in = new TarsInputStream(new byte[]{0, 0, 1}, 1);
        assertEquals(1, in.read(0, 0, true));
        in.wrap(new byte[]{12});
        assertEquals(0, in.read(42, 0, true));
        assertEquals(42, in.read(42, 1, false));
    }
}
