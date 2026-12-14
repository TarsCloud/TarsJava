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
package com.qq.tars.client.rpc.loadbalance;

import com.qq.tars.client.ServantProxyConfig;
import com.qq.tars.client.util.ParseTools;
import com.qq.tars.common.support.Endpoint;
import com.qq.tars.common.util.Constants;
import com.qq.tars.rpc.common.InvokeContext;
import com.qq.tars.rpc.common.Invoker;
import com.qq.tars.rpc.common.Url;
import com.qq.tars.rpc.common.exc.NoInvokerException;
import com.qq.tars.support.query.prx.EndpointF;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.Assert.*;

/**
 * Load balancer (RoundRobin, Static Weight, Hash, Consistent Hash) and EndpointF parsing tests
 * ported from TarsGo ({@code selector/roundrobin/round_robin_test.go},
 * {@code selector/consistenthash/consistenthash_new_test.go}, {@code hash_func_test.go},
 * {@code util/endpoint/parse_test.go}).
 */
public class LoadBalanceAndSelectorTest {

    private static final class StubInvoker implements Invoker<Object> {
        private final Url url;
        private volatile boolean available = true;

        StubInvoker(String host, int port, int weightType, int weight) {
            Map<String, String> params = new HashMap<>();
            params.put(Constants.TARS_CLIENT_ACTIVE, "true");
            params.put(Constants.TARS_CLIENT_WEIGHT_TYPE, String.valueOf(weightType));
            params.put(Constants.TARS_CLIENT_WEIGHT, String.valueOf(weight));
            this.url = new Url("tars", host, port, "TestApp.LbServer.LbObj", params);
        }

        @Override
        public Class<Object> getApi() {
            return Object.class;
        }

        @Override
        public Url getUrl() {
            return url;
        }

        @Override
        public boolean isAvailable() {
            return available;
        }

        public void setAvailable(boolean available) {
            this.available = available;
        }

        @Override
        public void destroy() {
            this.available = false;
        }

        @Override
        public Object invoke(InvokeContext context) {
            return url.getHost() + ":" + url.getPort();
        }
    }

    private static InvokeContext contextWithAttachment(String key, String value) {
        Map<String, String> attachments = Collections.singletonMap(key, value);
        return new InvokeContext() {
            private Invoker<?> invoker;

            @Override
            public void setInvoker(Invoker<?> invoker) {
                this.invoker = invoker;
            }

            @Override
            public Invoker<?> getInvoker() {
                return invoker;
            }

            @Override
            public String getMethodName() {
                return "test";
            }

            @Override
            public Class<?>[] getParameterTypes() {
                return new Class<?>[0];
            }

            @Override
            public Object[] getArguments() {
                return new Object[0];
            }

            @Override
            public Map<String, String> getAttachments() {
                return attachments;
            }

            @Override
            public String getAttachment(String k) {
                return attachments.get(k);
            }

            @Override
            public String getAttachment(String k, String defaultValue) {
                return attachments.getOrDefault(k, defaultValue);
            }
        };
    }

    private static ServantProxyConfig newConfig() {
        return new ServantProxyConfig("TestApp.LbServer.LbObj@tcp -h 127.0.0.1 -p 19386");
    }

    /**
     * Ported from TarsGo {@code round_robin_test.go#TestRoundRobin}:
     * verifies equal distribution, weighted distribution (including weights > 127), and node removal.
     */
    @Test
    public void testRoundRobinEqualWeightedAndNodeRemoval() throws Exception {
        ServantProxyConfig cfg = newConfig();
        RoundRobinLoadBalance<Object> lb = new RoundRobinLoadBalance<>(cfg);

        StubInvoker n1 = new StubInvoker("127.0.0.1", 19386, 1, 300);
        StubInvoker n2 = new StubInvoker("127.0.0.2", 19387, 1, 300);
        StubInvoker n3 = new StubInvoker("127.0.0.3", 19388, 1, 300);
        StubInvoker n4 = new StubInvoker("127.0.0.4", 19388, 1, 300);
        lb.refresh(Arrays.asList(n1, n2, n3, n4));

        Map<String, Integer> stats = new HashMap<>();
        for (int i = 0; i < 80; i++) {
            Invoker<Object> picked = lb.select(null);
            stats.merge(picked.getUrl().getHost(), 1, Integer::sum);
        }
        assertEquals(Integer.valueOf(20), stats.get("127.0.0.1"));
        assertEquals(Integer.valueOf(20), stats.get("127.0.0.2"));
        assertEquals(Integer.valueOf(20), stats.get("127.0.0.3"));
        assertEquals(Integer.valueOf(20), stats.get("127.0.0.4"));

        // Remove node 4 -> remaining 3 nodes split 81 requests evenly (27 each)
        lb.refresh(Arrays.asList(n1, n2, n3));
        Map<String, Integer> afterRemove = new HashMap<>();
        for (int i = 0; i < 81; i++) {
            Invoker<Object> picked = lb.select(null);
            afterRemove.merge(picked.getUrl().getHost(), 1, Integer::sum);
        }
        assertEquals(Integer.valueOf(27), afterRemove.get("127.0.0.1"));
        assertEquals(Integer.valueOf(27), afterRemove.get("127.0.0.2"));
        assertEquals(Integer.valueOf(27), afterRemove.get("127.0.0.3"));
        assertNull(afterRemove.get("127.0.0.4"));

        // Unequal static weights (weights 200 : 100 -> exact 2:1 traffic ratio)
        StubInvoker heavy = new StubInvoker("10.0.0.1", 10000, 1, 200);
        StubInvoker light = new StubInvoker("10.0.0.2", 10000, 1, 100);
        lb.refresh(Arrays.asList(heavy, light));
        Map<String, Integer> weighted = new HashMap<>();
        for (int i = 0; i < 300; i++) {
            Invoker<Object> picked = lb.select(null);
            weighted.merge(picked.getUrl().getHost(), 1, Integer::sum);
        }
        assertEquals(Integer.valueOf(200), weighted.get("10.0.0.1"));
        assertEquals(Integer.valueOf(100), weighted.get("10.0.0.2"));

        // Empty invokers throws NoInvokerException
        lb.refresh(Collections.emptyList());
        try {
            lb.select(null);
            fail("expected NoInvokerException when invoker list is empty");
        } catch (NoInvokerException expected) {
        }
    }

    @Test
    public void testHashLoadBalanceDeterministicAndNodeDistribution() throws Exception {
        ServantProxyConfig cfg = newConfig();
        HashLoadBalance<Object> lb = new HashLoadBalance<>(cfg);

        StubInvoker n1 = new StubInvoker("10.0.1.1", 10001, 0, 0);
        StubInvoker n2 = new StubInvoker("10.0.1.2", 10002, 0, 0);
        StubInvoker n3 = new StubInvoker("10.0.1.3", 10003, 0, 0);
        lb.refresh(Arrays.asList(n1, n2, n3));

        // Same hash key always maps to the same node
        InvokeContext ctxA = contextWithAttachment(Constants.TARS_HASH, "1476478819");
        String firstHost = lb.select(ctxA).getUrl().getHost();
        for (int i = 0; i < 20; i++) {
            assertEquals(firstHost, lb.select(ctxA).getUrl().getHost());
        }

        // Across distinct hash keys, all 3 nodes are hit
        Set<String> hostsHit = new HashSet<>();
        for (long key = 0; key < 30; key++) {
            hostsHit.add(lb.select(contextWithAttachment(Constants.TARS_HASH, String.valueOf(key))).getUrl().getHost());
        }
        assertEquals(3, hostsHit.size());
    }

    /**
     * Ported from TarsGo {@code consistenthash_new_test.go} & {@code hash_func_test.go}:
     * verifies deterministic consistent-hash ring mapping, multi-node distribution, and weighted virtual nodes.
     */
    @Test
    public void testConsistentHashRingDeterminismBalanceAndMinimalDisruption() throws Exception {
        ServantProxyConfig cfg = newConfig();
        ConsistentHashLoadBalance<Object> lb = new ConsistentHashLoadBalance<>(cfg);

        StubInvoker n1 = new StubInvoker("10.160.129.102", 10000, 0, 0);
        StubInvoker n2 = new StubInvoker("10.160.129.105", 10000, 0, 0);
        StubInvoker n3 = new StubInvoker("10.160.129.108", 10000, 0, 0);
        List<Invoker<Object>> threeNodes = Arrays.asList(n1, n2, n3);
        lb.refresh(threeNodes);

        // Ring contains virtual nodes for all 3 servers
        TreeMap<Long, Invoker<Object>> ring = LoadBalanceHelper.buildConsistentHashCircle(threeNodes, cfg);
        assertNotNull(ring);
        assertTrue("expected virtual nodes on consistent hash ring, size=" + ring.size(), ring.size() >= 100);

        // Deterministic mapping for TarsGo test hash codes (#12723353 -> 1476478819, #12723353_native -> 268793112)
        String room1Host = lb.select(contextWithAttachment(Constants.TARS_CONSISTENT_HASH, "1476478819")).getUrl().getHost();
        String room2Host = lb.select(contextWithAttachment(Constants.TARS_CONSISTENT_HASH, "268793112")).getUrl().getHost();
        for (int i = 0; i < 10; i++) {
            assertEquals(room1Host, lb.select(contextWithAttachment(Constants.TARS_CONSISTENT_HASH, "1476478819")).getUrl().getHost());
            assertEquals(room2Host, lb.select(contextWithAttachment(Constants.TARS_CONSISTENT_HASH, "268793112")).getUrl().getHost());
        }

        // Distribution across 300 keys hits all 3 nodes and adding a 4th node preserves most existing mappings
        Map<Integer, String> beforeAdd = new HashMap<>();
        Set<String> hostsBefore = new HashSet<>();
        for (int i = 0; i < 300; i++) {
            long hashKey = (i * 2654435761L) & 0xFFFFFFFFL;
            String host = lb.select(contextWithAttachment(Constants.TARS_CONSISTENT_HASH, String.valueOf(hashKey))).getUrl().getHost();
            beforeAdd.put(i, host);
            hostsBefore.add(host);
        }
        assertEquals(3, hostsBefore.size());

        StubInvoker n4 = new StubInvoker("10.160.129.111", 10000, 0, 0);
        lb.refresh(Arrays.asList(n1, n2, n3, n4));
        int preserved = 0;
        for (int i = 0; i < 300; i++) {
            long hashKey = (i * 2654435761L) & 0xFFFFFFFFL;
            String host = lb.select(contextWithAttachment(Constants.TARS_CONSISTENT_HASH, String.valueOf(hashKey))).getUrl().getHost();
            if (host.equals(beforeAdd.get(i))) {
                preserved++;
            }
        }
        // Theoretically ~75% (225/300) keys remain on the same node when scaling 3 -> 4 nodes
        assertTrue("expected consistent hashing to preserve >50% of keys on 3->4 scale, preserved=" + preserved, preserved > 150);
    }

    /**
     * Ported from TarsGo {@code util/endpoint/parse_test.go}: verifies {@code Endpoint},
     * {@code EndpointF}, and {@code ParseTools} conversions for tcp/udp/ssl and weight/set attributes.
     */
    @Test
    public void testEndpointAndEndpointFParseRoundTrip() {
        Endpoint tcp = Endpoint.parseString("tcp -h 127.0.0.1 -p 19386 -t 60000");
        assertEquals("tcp", tcp.type());
        assertEquals("127.0.0.1", tcp.host());
        assertEquals(19386, tcp.port());
        assertEquals(60000, tcp.timeout());

        Endpoint udp = Endpoint.parseString("udp -h 127.0.0.1 -p 19386 -t 60000");
        assertEquals("udp", udp.type());
        assertEquals(19386, udp.port());

        Endpoint ssl = Endpoint.parseString("ssl -h 127.0.0.1 -p 19386 -t 60000 -g 10");
        assertEquals("ssl", ssl.type());
        assertEquals(10, ssl.grid());

        EndpointF ep1 = new EndpointF();
        ep1.host = "127.0.0.1";
        ep1.port = 19386;
        ep1.istcp = 1;
        ep1.grid = 10;
        ep1.setId = "sz.a.1";
        ep1.weightType = 1;
        ep1.weight = 100;

        EndpointF ep2 = new EndpointF();
        ep2.host = "127.0.0.2";
        ep2.port = 19387;
        ep2.istcp = 0;
        ep2.grid = 0;

        String objString = ParseTools.parse(Arrays.asList(ep1, ep2), "TestApp.DemoServer.DemoObj");
        assertNotNull(objString);
        assertTrue(objString.startsWith("TestApp.DemoServer.DemoObj@"));

        ServantProxyConfig cfg = new ServantProxyConfig(objString);
        List<Url> urls = ParseTools.parse(cfg);
        assertEquals(2, urls.size());

        Url u1 = urls.get(0);
        assertEquals("127.0.0.1", u1.getHost());
        assertEquals(19386, u1.getPort());
        assertEquals(Boolean.FALSE, u1.getParameter(Constants.TARS_CLIENT_UDPMODE, true));
        assertEquals("sz.a.1", u1.getParameter(Constants.TARS_CLIENT_SETDIVISION));
        assertEquals(1, u1.getParameter(Constants.TARS_CLIENT_WEIGHT_TYPE, 0));
        assertEquals(100, u1.getParameter(Constants.TARS_CLIENT_WEIGHT, 0));

        Url u2 = urls.get(1);
        assertEquals("127.0.0.2", u2.getHost());
        assertEquals(19387, u2.getPort());
        assertEquals(Boolean.TRUE, u2.getParameter(Constants.TARS_CLIENT_UDPMODE, false));
    }
}
