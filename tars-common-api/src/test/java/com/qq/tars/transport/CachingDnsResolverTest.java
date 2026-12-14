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
package com.qq.tars.transport;

import com.qq.tars.common.support.Endpoint;
import org.junit.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.*;

/**
 * Unit tests for {@link DnsResolver}, {@link CachingDnsResolver}, and {@link TransportEndpoint}.
 */
public class CachingDnsResolverTest {

    @Test
    public void testIpLiteralsAndWildcardBypassLookupAndCache() throws Exception {
        AtomicInteger lookups = new AtomicInteger(0);
        CachingDnsResolver resolver = new CachingDnsResolver(host -> {
            lookups.incrementAndGet();
            throw new UnknownHostException("should not query DNS for literal: " + host);
        }, 30_000L, 5_000L);

        assertTrue(DnsResolver.isIpLiteral("127.0.0.1"));
        assertTrue(DnsResolver.isIpLiteral("::1"));
        assertTrue(DnsResolver.isIpLiteral("[::1]"));
        assertTrue(DnsResolver.isIpLiteral("*"));
        assertFalse(DnsResolver.isIpLiteral("service.tars.local"));

        assertEquals("127.0.0.1", resolver.resolve("127.0.0.1").getHostAddress());
        assertEquals("0.0.0.0", resolver.resolve("*").getHostAddress());
        assertTrue(resolver.resolve("[::1]").isLoopbackAddress());
        assertEquals(0, lookups.get());
        assertEquals(0, resolver.cacheSize());
    }

    @Test
    public void testPositiveTtlCachingExpirationAndInvalidation() throws Exception {
        AtomicLong fakeClockNanos = new AtomicLong(1_000_000_000L);
        AtomicInteger lookups = new AtomicInteger(0);
        InetAddress ip1 = InetAddress.getByAddress("svc.tars.test", new byte[]{10, 0, 0, 1});
        InetAddress ip2 = InetAddress.getByAddress("svc.tars.test", new byte[]{10, 0, 0, 2});

        CachingDnsResolver resolver = new CachingDnsResolver(
                host -> {
                    int call = lookups.incrementAndGet();
                    return Collections.singletonList(call == 1 ? ip1 : ip2);
                },
                1000L,
                500L,
                fakeClockNanos::get);

        // Initial lookup + case-insensitive cache hit
        assertEquals("10.0.0.1", resolver.resolve("svc.tars.test").getHostAddress());
        assertEquals("10.0.0.1", resolver.resolve("SVC.TARS.TEST").getHostAddress());
        assertEquals(1, lookups.get());
        assertEquals(1, resolver.cacheSize());

        // Advance past 1000ms positive TTL -> re-resolves to ip2
        fakeClockNanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(1001L));
        assertEquals("10.0.0.2", resolver.resolve("svc.tars.test").getHostAddress());
        assertEquals(2, lookups.get());

        // Explicit invalidation forces immediate refresh
        resolver.invalidate("svc.tars.test");
        assertEquals(0, resolver.cacheSize());
        assertEquals("10.0.0.2", resolver.resolve("svc.tars.test").getHostAddress());
        assertEquals(3, lookups.get());

        resolver.invalidateAll();
        assertEquals(0, resolver.cacheSize());
    }

    @Test
    public void testNegativeTtlCachingAndRecovery() throws Exception {
        AtomicLong fakeClockNanos = new AtomicLong(1_000_000_000L);
        AtomicInteger lookups = new AtomicInteger(0);
        AtomicBoolean healthy = new AtomicBoolean(false);
        InetAddress recoveredIp = InetAddress.getByAddress("flaky.tars.test", new byte[]{10, 1, 2, 3});

        CachingDnsResolver resolver = new CachingDnsResolver(
                host -> {
                    lookups.incrementAndGet();
                    if (!healthy.get()) {
                        throw new UnknownHostException("NXDOMAIN: " + host);
                    }
                    return Collections.singletonList(recoveredIp);
                },
                5000L,
                500L,
                fakeClockNanos::get);

        // First lookup fails and is negatively cached
        try {
            resolver.resolve("flaky.tars.test");
            fail("expected UnknownHostException");
        } catch (UnknownHostException expected) {
        }
        assertEquals(1, lookups.get());

        // Even if DNS becomes healthy, negative cache serves error until negative TTL expires
        healthy.set(true);
        try {
            resolver.resolve("flaky.tars.test");
            fail("expected cached UnknownHostException");
        } catch (UnknownHostException expected) {
        }
        assertEquals(1, lookups.get());

        // Advance past 500ms negative TTL -> recovers
        fakeClockNanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(501L));
        assertEquals("10.1.2.3", resolver.resolve("flaky.tars.test").getHostAddress());
        assertEquals(2, lookups.get());
    }

    @Test
    public void testMultiIpRoundRobinRotation() throws Exception {
        InetAddress ip1 = InetAddress.getByAddress("multi.tars.test", new byte[]{10, 0, 1, 1});
        InetAddress ip2 = InetAddress.getByAddress("multi.tars.test", new byte[]{10, 0, 1, 2});
        InetAddress ip3 = InetAddress.getByAddress("multi.tars.test", new byte[]{10, 0, 1, 3});

        CachingDnsResolver resolver = new CachingDnsResolver(
                host -> Arrays.asList(ip1, ip2, ip3),
                30_000L,
                5_000L);

        List<InetSocketAddress> all = resolver.resolveAll("multi.tars.test", 10000);
        assertEquals(3, all.size());
        assertEquals(10000, all.get(0).getPort());

        assertEquals("10.0.1.1", resolver.resolveNext("multi.tars.test", 10000).getAddress().getHostAddress());
        assertEquals("10.0.1.2", resolver.resolveNext("multi.tars.test", 10000).getAddress().getHostAddress());
        assertEquals("10.0.1.3", resolver.resolveNext("multi.tars.test", 10000).getAddress().getHostAddress());
        assertEquals("10.0.1.1", resolver.resolveNext("multi.tars.test", 10000).getAddress().getHostAddress());
    }

    @Test
    public void testTransportEndpointParsingAndConversions() {
        TransportEndpoint ipv4 = TransportEndpoint.parseHostPort("127.0.0.1:18080");
        assertEquals("tcp", ipv4.getProtocol());
        assertEquals("127.0.0.1", ipv4.getHost());
        assertEquals(18080, ipv4.getPort());
        assertEquals("tcp://127.0.0.1:18080", ipv4.toString());

        TransportEndpoint ipv6 = TransportEndpoint.parseHostPort("[::1]:19090");
        assertEquals("::1", ipv6.getHost());
        assertEquals(19090, ipv6.getPort());
        assertEquals("tcp://[::1]:19090", ipv6.toString());

        TransportEndpoint hostname = TransportEndpoint.parseHostPort("my-service.internal:9999");
        assertEquals("my-service.internal", hostname.getHost());
        assertEquals(9999, hostname.getPort());

        Endpoint ep = Endpoint.parseString("tcp -h api.tars.test -p 12345 -t 8000");
        TransportEndpoint fromEp = TransportEndpoint.fromEndpoint(ep);
        assertEquals("api.tars.test", fromEp.getHost());
        assertEquals(12345, fromEp.getPort());
        assertEquals(8000, fromEp.getTimeoutMs());
    }
}
