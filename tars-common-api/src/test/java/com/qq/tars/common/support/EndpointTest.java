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
package com.qq.tars.common.support;

import com.qq.tars.client.ServantProxyConfig;
import com.qq.tars.client.util.ParseTools;
import com.qq.tars.rpc.common.Url;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

/**
 * Ported from TarsCpp {@code unit-test/util/test_tc_endpoint.cpp} and extended for TarsJava's
 * {@link Endpoint} and {@link ParseTools} endpoint parsing.
 */
public class EndpointTest {

    @Test
    public void testSeparateSingleEndpoints() {
        List<String> eps = ParseTools.splitEndpoints("udp -h ::1 -p 25460 -t 60000");
        assertEquals(1, eps.size());
        assertEquals("udp -h ::1 -p 25460 -t 60000", eps.get(0));

        eps = ParseTools.splitEndpoints("tcp -h ::1 -p 25460 -t 60000");
        assertEquals(1, eps.size());
        assertEquals("tcp -h ::1 -p 25460 -t 60000", eps.get(0));

        eps = ParseTools.splitEndpoints("ssl -h ::1 -p 25460 -t 60000");
        assertEquals(1, eps.size());
        assertEquals("ssl -h ::1 -p 25460 -t 60000", eps.get(0));

        eps = ParseTools.splitEndpoints(" tcp -h ::1 -p 25460 -t 60000 ");
        assertEquals(1, eps.size());
        assertEquals("tcp -h ::1 -p 25460 -t 60000", eps.get(0));

        eps = ParseTools.splitEndpoints(" tcp -h ::1 -p 25460 -t 60000: ");
        assertEquals(1, eps.size());
        assertEquals("tcp -h ::1 -p 25460 -t 60000", eps.get(0));
    }

    @Test
    public void testSeparateMultipleEndpointsWithIPv6AndIPv4() {
        String raw = " udp -h ::1 -p 25460 -t 60000 : tcp -h 127.0.0.1 -p 25460 -t 60000 : ssl -h ::1 -p 25460 -t 60000: ";
        List<String> eps = ParseTools.splitEndpoints(raw);
        assertEquals(3, eps.size());
        assertEquals("udp -h ::1 -p 25460 -t 60000", eps.get(0));
        assertEquals("tcp -h 127.0.0.1 -p 25460 -t 60000", eps.get(1));
        assertEquals("ssl -h ::1 -p 25460 -t 60000", eps.get(2));
    }

    @Test
    public void testParseEndpointFieldsDefaultsAndRoundTrip() {
        Endpoint tcp = Endpoint.parseString(" tcp -h 127.0.0.1 -p 18080 -t 60000 -g 2 -q 5 -s sz.a.1 ");
        assertNotNull(tcp);
        assertEquals("tcp", tcp.type());
        assertEquals("127.0.0.1", tcp.host());
        assertEquals(18080, tcp.port());
        assertEquals(60000, tcp.timeout());
        assertEquals(2, tcp.grid());
        assertEquals(5, tcp.qos());
        assertEquals("sz.a.1", tcp.setDivision());
        assertEquals(tcp, Endpoint.parseString(tcp.toString()));

        Endpoint udpV6 = Endpoint.parseString("UDP -h ::1 -p 25460");
        assertNotNull(udpV6);
        assertEquals("udp", udpV6.type());
        assertEquals("::1", udpV6.host());
        assertEquals(25460, udpV6.port());
        assertEquals(3000, udpV6.timeout());
        assertNotEquals(tcp, udpV6);

        Endpoint wildcard = Endpoint.parseString("tcp -h * -p 9000 -t 5000");
        assertNotNull(wildcard);
        assertEquals("0.0.0.0", wildcard.host());
        assertEquals(9000, wildcard.port());
    }

    @Test
    public void testParseInvalidEndpointsReturnsNull() {
        assertNull(Endpoint.parseString(null));
        assertNull(Endpoint.parseString("   "));
        assertNull(Endpoint.parseString("http -h 127.0.0.1 -p 8080"));
        assertNull(Endpoint.parseString("tcp -p 8080"));
        assertNull(Endpoint.parseString("tcp -h 127.0.0.1 -p -1"));
        assertNull(Endpoint.parseString("tcp -h 127.0.0.1 -p 70000"));
        assertNull(Endpoint.parseString("tcp -h 127.0.0.1 -p 8080 -t 0"));
        assertNull(Endpoint.parseString("tcp -h 127.0.0.1 -p 8080 -g -1"));
    }

    @Test
    public void testParseToolsMultiEndpointIncludingIPv6() {
        ServantProxyConfig cfg = new ServantProxyConfig(
                "TestApp.TestServer.TestObj@tcp -h 127.0.0.1 -p 10001 -t 5000 : tcp -h ::1 -p 10002 -t 5000");
        List<Url> urls = ParseTools.parse(cfg);
        assertEquals(2, urls.size());
        assertEquals("127.0.0.1", urls.get(0).getHost());
        assertEquals(10001, urls.get(0).getPort());
        assertEquals("::1", urls.get(1).getHost());
        assertEquals(10002, urls.get(1).getPort());
    }
}
