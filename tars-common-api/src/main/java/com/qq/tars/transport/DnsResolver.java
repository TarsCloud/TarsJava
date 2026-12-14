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

import io.netty.util.NetUtil;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Pluggable DNS and host address resolver for the Tars transport layer.
 *
 * <p>Supports IPv4/IPv6 literal fast-path detection, multi-IP resolution for load balancing
 * and connection failover, TTL caching, and asynchronous lookup.
 */
public interface DnsResolver {

    /**
     * Resolve all addresses associated with {@code host}.
     *
     * @param host IP literal, wildcard ({@code *}), or DNS hostname
     * @return non-empty list of resolved {@link InetAddress} entries
     * @throws UnknownHostException if the host cannot be resolved
     */
    List<InetAddress> resolveAll(String host) throws UnknownHostException;

    /**
     * Resolve a single primary address for {@code host}.
     */
    default InetAddress resolve(String host) throws UnknownHostException {
        List<InetAddress> all = resolveAll(host);
        if (all == null || all.isEmpty()) {
            throw new UnknownHostException("No addresses resolved for host: " + host);
        }
        return all.get(0);
    }

    /**
     * Resolve all socket addresses for {@code host} and {@code port}.
     */
    default List<InetSocketAddress> resolveAll(String host, int port) throws UnknownHostException {
        List<InetAddress> addrs = resolveAll(host);
        List<InetSocketAddress> result = new ArrayList<>(addrs.size());
        for (InetAddress addr : addrs) {
            result.add(new InetSocketAddress(addr, port));
        }
        return result;
    }

    /**
     * Resolve a single socket address for {@code host} and {@code port}.
     */
    default InetSocketAddress resolve(String host, int port) throws UnknownHostException {
        return new InetSocketAddress(resolve(host), port);
    }

    /**
     * Asynchronously resolve all addresses for {@code host}.
     */
    default CompletableFuture<List<InetAddress>> resolveAllAsync(String host) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return resolveAll(host);
            } catch (UnknownHostException e) {
                throw new RuntimeException(e);
            }
        });
    }

    /**
     * Invalidate cached DNS records for a specific host (no-op if uncached).
     */
    default void invalidate(String host) {
    }

    /**
     * Invalidate all cached DNS records (no-op if uncached).
     */
    default void invalidateAll() {
    }

    /**
     * Normalize host string (trim whitespace, strip IPv6 brackets, map {@code *} to {@code 0.0.0.0}).
     */
    static String normalizeHost(String host) {
        if (host == null) {
            return "";
        }
        String trimmed = host.trim();
        if ("*".equals(trimmed)) {
            return "0.0.0.0";
        }
        if (trimmed.length() >= 2 && trimmed.startsWith("[") && trimmed.endsWith("]")) {
            return trimmed.substring(1, trimmed.length() - 1).trim();
        }
        return trimmed;
    }

    /**
     * Return {@code true} if {@code host} is an IPv4/IPv6 literal (no DNS query needed).
     */
    static boolean isIpLiteral(String host) {
        String normalized = normalizeHost(host);
        if (normalized.isEmpty()) {
            return false;
        }
        return NetUtil.isValidIpV4Address(normalized) || NetUtil.isValidIpV6Address(normalized);
    }
}
