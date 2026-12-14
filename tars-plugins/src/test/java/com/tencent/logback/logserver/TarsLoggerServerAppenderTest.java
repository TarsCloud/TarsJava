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
package com.tencent.logback.logserver;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.core.encoder.EncoderBase;
import com.qq.tars.protocol.tars.TarsInputStream;
import com.qq.tars.rpc.protocol.tars.TarsBodyWriter;
import com.qq.tars.rpc.protocol.tars.TarsServantDispatcher;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.rpc.protocol.tars.TarsServantResponse;
import com.qq.tars.server.core.TarsNativeServer;
import com.qq.tars.support.log.prx.LogInfo;
import org.junit.Test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Verifies {@link TarsLoggerServerAppender} creates its {@code LogPrx} via zero-reflection
 * {@code LogPrx.PROXY} and delivers log lines over real Tars RPC.
 */
public class TarsLoggerServerAppenderTest {

    @Test
    public void testAppenderSendsLogViaStaticLogPrx() throws Exception {
        String logObj = "tars.tarslog.LogObj";
        BlockingQueue<LogInfo> receivedInfos = new LinkedBlockingQueue<>();
        BlockingQueue<List<String>> receivedLines = new LinkedBlockingQueue<>();

        TarsServantDispatcher<Object> mockLogDispatcher = new TarsServantDispatcher<Object>() {
            private final LogInfo infoProto = new LogInfo();
            private final List<String> bufferProto = List.of("");

            @Override
            public Class<Object> apiClass() {
                return Object.class;
            }

            @Override
            public Object servantImpl() {
                return this;
            }

            @Override
            public TarsBodyWriter dispatch(TarsServantRequest req, TarsInputStream is,
                                           TarsServantResponse resp, Charset charset) {
                if (!"loggerbyInfo".equals(req.getFunctionName())) {
                    return TarsServantDispatcher.NO_FUNC;
                }
                LogInfo info = (LogInfo) is.read(infoProto, 1, true);
                List<String> lines = is.readArray(bufferProto, 2, true);
                receivedInfos.offer(info);
                receivedLines.offer(new ArrayList<>(lines));
                return null;
            }
        };

        try (TarsNativeServer server = TarsNativeServer.builder()
                .app("tars")
                .server("tarslog")
                .bind("127.0.0.1", 0)
                .shutdownHook(false)
                .servant(logObj, mockLogDispatcher)
                .build()
                .start()) {

            int port = server.getBoundPort();
            assertTrue(port > 0);

            LoggerContext lc = new LoggerContext();
            TarsLoggerServerAppender<String> appender = new TarsLoggerServerAppender<>();
            appender.setContext(lc);
            appender.setName("app-log");
            appender.setAppName("TestApp");
            appender.setServiceName("TestServer");
            appender.setLogserverObjname(logObj + "@tcp -h 127.0.0.1 -p " + port + " -t 5000");
            appender.setEncoder(new EncoderBase<String>() {
                @Override
                public byte[] headerBytes() {
                    return new byte[0];
                }

                @Override
                public byte[] encode(String event) {
                    return event.getBytes(StandardCharsets.UTF_8);
                }

                @Override
                public byte[] footerBytes() {
                    return new byte[0];
                }
            });
            appender.start();
            try {
                assertTrue(appender.isStarted());
                appender.doAppend("hello-from-tars-plugins");

                LogInfo info = receivedInfos.poll(5, TimeUnit.SECONDS);
                List<String> lines = receivedLines.poll(5, TimeUnit.SECONDS);
                assertNotNull("Expected LogInfo to be delivered", info);
                assertNotNull("Expected log lines to be delivered", lines);
                assertEquals("TestApp", info.getAppname());
                assertEquals("TestServer", info.getServername());
                assertEquals("app-log", info.getSFilename());
                assertEquals(1, lines.size());
                assertEquals("hello-from-tars-plugins\n", lines.get(0));
            } finally {
                appender.stop();
            }
        }
    }
}
