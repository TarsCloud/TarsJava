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
package com.qq.tars.common.util;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.*;

/**
 * Unit tests for {@link Config} ported from TarsCpp {@code unit-test/util/test_tc_config.cpp}
 * and TarsGo {@code tars/util/conf/conf_test.go}.
 */
public class ConfigTest {

    private static final String SAMPLE_TARS_CONF =
            "# Tars application config\r\n" +
            "<tars>\r\n" +
            "  <application>\r\n" +
            "    <server>\r\n" +
            "      app=TestApp\r\n" +
            "      server=DemoServer\r\n" +
            "      node=tars.tarsnode.ServerObj@tcp -h 127.0.0.1 -p 19386 -t 60000\r\n" +
            "      threads=8\r\n" +
            "      enable-set=true\r\n" +
            "      flag-without-equals\r\n" +
            "      empty-val=\r\n" +
            "      <TestApp.DemoServer.HelloObjAdapter>\r\n" +
            "        endpoint=tcp -h 127.0.0.1 -p 10000 -t 60000\r\n" +
            "        servant=TestApp.DemoServer.HelloObj\r\n" +
            "      </TestApp.DemoServer.HelloObjAdapter>\r\n" +
            "      <EmptyAdapter/>\r\n" +
            "    </server>\r\n" +
            "    <client>\r\n" +
            "      locator=tars.tarsregistry.QueryObj@tcp -h 127.0.0.1 -p 17890\r\n" +
            "      sample-rate=1000\r\n" +
            "      invalid-int=not-a-number\r\n" +
            "      escaped=a&amp;b&lt;c&gt;d&quot;e&nbsp;f\r\n" +
            "    </client>\r\n" +
            "  </application>\r\n" +
            "</tars>\r\n";

    @Test
    public void testNestedDomainsKeysDefaultsAndTypedGetters() {
        Config conf = Config.parse(SAMPLE_TARS_CONF);

        assertEquals("TestApp", conf.get("/tars/application/server<app>"));
        assertEquals("DemoServer", conf.get("/tars/application/server<server>"));
        assertEquals("tars.tarsnode.ServerObj@tcp -h 127.0.0.1 -p 19386 -t 60000",
                conf.get("/tars/application/server<node>"));
        assertEquals("tcp -h 127.0.0.1 -p 10000 -t 60000",
                conf.get("/tars/application/server/TestApp.DemoServer.HelloObjAdapter<endpoint>"));

        // Keys without '=' or with empty value map to ""
        assertEquals("", conf.get("/tars/application/server<flag-without-equals>"));
        assertEquals("", conf.get("/tars/application/server<empty-val>"));
        assertEquals("", conf.get("/tars/application/server<empty-val>", "fallback"));

        // Missing keys return null or default fallback
        assertNull(conf.get("/tars/application/server<missing>"));
        assertEquals("fallback", conf.get("/tars/application/server<missing>", "fallback"));
        assertEquals("fallback", conf.get("/nonexistent<key>", "fallback"));

        // Typed getters
        assertEquals(8, conf.getInt("/tars/application/server<threads>", -1));
        assertEquals(1000, conf.getInt("/tars/application/client<sample-rate>", -1));
        assertEquals(99, conf.getInt("/tars/application/client<missing-int>", 99));
        assertEquals(77, conf.getInt("/tars/application/client<invalid-int>", 77));

        assertTrue(conf.getBool("/tars/application/server<enable-set>", false));
        assertTrue(conf.getBool("/tars/application/server<missing-bool>", true));
        assertFalse(conf.getBool("/tars/application/server<app>", true));
    }

    @Test
    public void testSubTagsSubKeysOrderAndSelfClosingDomain() {
        Config conf = Config.parse(SAMPLE_TARS_CONF);

        assertEquals(Collections.singletonList("tars"), conf.getSubTags(""));
        assertEquals(Collections.singletonList("application"), conf.getSubTags("/tars"));
        assertEquals(Arrays.asList("server", "client"), conf.getSubTags("/tars/application"));
        assertEquals(
                Arrays.asList("TestApp.DemoServer.HelloObjAdapter", "EmptyAdapter"),
                conf.getSubTags("/tars/application/server"));
        assertTrue(conf.getSubTags("/tars/application/server/EmptyAdapter").isEmpty());
        assertTrue(conf.getSubKeys("/tars/application/server/EmptyAdapter").isEmpty());

        assertEquals(
                Arrays.asList("app", "server", "node", "threads", "enable-set", "flag-without-equals", "empty-val"),
                conf.getSubKeys("/tars/application/server"));
        assertEquals(
                Arrays.asList("locator", "sample-rate", "invalid-int", "escaped"),
                conf.getSubKeys("/tars/application/client"));
    }

    @Test
    public void testHtmlEntityUnescaping() {
        Config conf = Config.parse(SAMPLE_TARS_CONF);

        assertEquals("a&amp;b&lt;c&gt;d&quot;e&nbsp;f", conf.get("/tars/application/client<escaped>", false));
        assertEquals("a&b<c>d\"e f", conf.get("/tars/application/client<escaped>", true));
    }

    @Test
    public void testToStringRoundTripSerialization() {
        Config original = Config.parse(SAMPLE_TARS_CONF);
        String serialized = original.toString();
        assertTrue(serialized.contains("<EmptyAdapter/>"));
        assertTrue(serialized.contains("app=TestApp"));

        Config reparsed = Config.parse(serialized);
        assertEquals(original.get("/tars/application/server<app>"), reparsed.get("/tars/application/server<app>"));
        assertEquals(original.get("/tars/application/client<locator>"), reparsed.get("/tars/application/client<locator>"));
        assertEquals(original.getSubTags("/tars/application/server"), reparsed.getSubTags("/tars/application/server"));
        assertEquals(original.getSubKeys("/tars/application/server"), reparsed.getSubKeys("/tars/application/server"));
        assertEquals(serialized, reparsed.toString());
    }

    @Test
    public void testParseFromReaderStreamAndFileWithUtf8() throws Exception {
        String utf8Conf = "<root>\n  greeting=你好Tars\n  count=42\n</root>\n";

        Config fromReader = Config.parse(new StringReader(utf8Conf));
        assertEquals("你好Tars", fromReader.get("/root<greeting>"));
        assertEquals(42, fromReader.getInt("/root<count>", 0));

        Config fromStream = Config.parse(
                new ByteArrayInputStream(utf8Conf.getBytes(StandardCharsets.UTF_8)),
                StandardCharsets.UTF_8);
        assertEquals("你好Tars", fromStream.get("/root<greeting>"));

        Path tempFile = Files.createTempFile("tars-config-test-", ".conf");
        try {
            Files.write(tempFile, utf8Conf.getBytes(StandardCharsets.UTF_8));
            Config fromFile = Config.parseFile(tempFile.toString(), StandardCharsets.UTF_8);
            assertEquals("你好Tars", fromFile.get("/root<greeting>"));
            assertEquals(42, fromFile.getInt("/root<count>", 0));
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }

    @Test
    public void testRejectsMalformedTagsAndNullContent() {
        try {
            Config.parse((String) null);
            fail("expected NullPointerException");
        } catch (NullPointerException expected) {
        }

        try {
            Config.parse("<root>\n  a=1\n</wrong>");
            fail("expected RuntimeException on mismatched closing tag");
        } catch (RuntimeException expected) {
            assertTrue(expected.getMessage().contains("Invalid tag end"));
        }

        try {
            Config.parse("<unclosed\n  a=1\n");
            fail("expected RuntimeException on malformed opening tag");
        } catch (RuntimeException expected) {
            assertTrue(expected.getMessage().contains("Invalid line"));
        }
    }
}
