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
package com.qq.tars.rpc.protocol.tup;

import com.qq.tars.support.log.prx.LogInfo;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for TUP (WUP) v2 and v3 serialization/deserialization via {@link UniAttribute}.
 */
public class UniAttributeTest {

    private static LogInfo sampleLogInfo() {
        LogInfo logInfo = new LogInfo();
        logInfo.appname = "TestApp";
        logInfo.servername = "TestServer";
        logInfo.sFilename = "access.log";
        logInfo.sFormat = "%Y%m%d";
        return logInfo;
    }

    @Test
    public void testTupVersion2StructAndPrimitivesRoundTrip() {
        UniAttribute out = new UniAttribute();
        out.setNewDataNull();
        out.setEncodeName(StandardCharsets.UTF_8);
        out.put("tReq", sampleLogInfo());
        out.put("count", 42);
        out.put("msg", "hello-tup-v2-中文");
        out.put("flag", true);

        byte[] encoded = out.encode();
        assertTrue(encoded.length > 0);

        UniAttribute in = new UniAttribute();
        in.setNewDataNull();
        in.setEncodeName(StandardCharsets.UTF_8);
        in.decodeVersion2(encoded);

        assertEquals(4, in.size());
        assertTrue(in.containsKey("tReq"));
        assertFalse(in.containsKey("missing"));

        LogInfo decoded = in.getByClass("tReq", new LogInfo());
        assertNotNull(decoded);
        assertEquals("TestApp", decoded.appname);
        assertEquals("TestServer", decoded.servername);
        assertEquals("access.log", decoded.sFilename);
        assertEquals("%Y%m%d", decoded.sFormat);

        assertEquals(Integer.valueOf(42), in.getByClass("count", 0));
        assertEquals("hello-tup-v2-中文", in.getByClass("msg", ""));
        assertEquals(Boolean.TRUE, in.getByClass("flag", Boolean.FALSE));
        assertNull(in.getByClass("missing", ""));
        assertEquals("fallback", in.getByClass("missing", "", "fallback"));
    }

    @Test
    public void testTupVersion3StructContainersAndBytesRoundTrip() {
        UniAttribute out = new UniAttribute();
        out.useVersion3();
        out.setEncodeName(StandardCharsets.UTF_8);

        byte[] rawBytes = new byte[]{0x00, 0x01, 0x7f, (byte) 0x80, (byte) 0xff};
        List<Integer> nums = Arrays.asList(-100, 0, 42, 100000);
        Map<String, String> meta = new HashMap<>();
        meta.put("env", "test");
        meta.put("lang", "java");

        out.put("info", sampleLogInfo());
        out.put("bytes", rawBytes);
        out.put("nums", nums);
        out.put("meta", meta);
        out.put("big", 9000000000123L);

        byte[] encoded = out.encode();
        assertTrue(encoded.length > 0);

        UniAttribute in = new UniAttribute();
        in.useVersion3();
        in.setEncodeName(StandardCharsets.UTF_8);
        in.decodeVersion3(encoded);

        assertEquals(5, in.size());
        LogInfo decodedInfo = in.getStruct("info", new LogInfo());
        assertNotNull(decodedInfo);
        assertEquals("TestApp", decodedInfo.appname);
        assertEquals("TestServer", decodedInfo.servername);
        assertEquals("access.log", decodedInfo.sFilename);

        assertArrayEquals(rawBytes, in.getByClass("bytes", new byte[]{0}));
        assertEquals(nums, in.getByClass("nums", Collections.singletonList(0)));
        assertEquals(meta, in.getByClass("meta", Collections.singletonMap("", "")));
        assertEquals(Long.valueOf(9000000000123L), in.getByClass("big", 0L));
        assertEquals("default-val", in.getByClass("absent", "", "default-val"));
    }
}
