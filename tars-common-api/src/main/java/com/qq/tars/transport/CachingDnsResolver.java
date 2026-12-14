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
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

/**
 * Thread-safe caching {@link DnsResolver} with IPv4/IPv6 literal fast-path, positive/negative TTLs,
 * and round-robin multi-IP rotation for connection load balancing and failover.
 */
public class CachingDnsResolver implements DnsResolver {

    public static final long DEFAULT_POSITIVE_TTL_MS = 30_000L;
    public static final long DEFAULT_NEGATIVE_TTL_MS = 5_000L;

    @FunctionalInterface
    public interface LookupFunction {
        List<InetAddress> lookup(String normalizedHost) throws UnknownHostException;
    }

    private static final class CacheEntry {
        final List<InetAddress> addresses;
        final UnknownHostException error;
        final long expiresAtNanos;

        CacheEntry(List<InetAddress> addresses, UnknownHostException error, long expiresAtNanos) {
            this.addresses = addresses;
            this.error = error;
            this.expiresAtNanos = expiresAtNanos;
        }

        boolean isExpired(long nowNanos) {
            return nowNanos >= expiresAtNanos;
        }
    }

    private final LookupFunction lookup;
    private final long positiveTtlNanos;
    private final long negativeTtlNanos;
    private final LongSupplier nanoClock;
    private final ConcurrentHashMap<String, CacheEntry> cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicInteger> rrCounters = new ConcurrentHashMap<>();

    public CachingDnsResolver() {
        this(DEFAULT_POSITIVE_TTL_MS, DEFAULT_NEGATIVE_TTL_MS);
    }

    public CachingDnsResolver(long positiveTtlMs, long negativeTtlMs) {
        this(CachingDnsResolver::systemLookup, positiveTtlMs, negativeTtlMs, System::nanoTime);
    }

    public CachingDnsResolver(LookupFunction lookup, long positiveTtlMs, long negativeTtlMs) {
        this(lookup, positiveTtlMs, negativeTtlMs, System::nanoTime);
    }

    public CachingDnsResolver(
            LookupFunction lookup,
            long positiveTtlMs,
            long negativeTtlMs,
            LongSupplier nanoClock) {
        this.lookup = Objects.requireNonNull(lookup, "lookup");
        this.positiveTtlNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(0L, positiveTtlMs));
        this.negativeTtlNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(0L, negativeTtlMs));
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");
    }

    public static List<InetAddress> systemLookup(String normalizedHost) throws UnknownHostException {
        InetAddress[] addrs = InetAddress.getAllByName(normalizedHost);
        if (addrs == null || addrs.length == 0) {
            throw new UnknownHostException("No addresses found for host: " + normalizedHost);
        }
        return Arrays.asList(addrs);
    }

    @Override
    public List<InetAddress> resolveAll(String host) throws UnknownHostException {
        String normalized = DnsResolver.normalizeHost(host);
        if (normalized.isEmpty()) {
            throw new UnknownHostException("Host must not be empty");
        }

        // Fast-path: IPv4 / IPv6 literals bypass DNS entirely without network or cache overhead
        InetAddress literal = parseIpLiteral(normalized);
        if (literal != null) {
            return Collections.singletonList(literal);
        }

        String cacheKey = normalized.toLowerCase(Locale.ROOT);
        long now = nanoClock.getAsLong();
        CacheEntry cached = cache.get(cacheKey);
        if (cached != null && !cached.isExpired(now)) {
            if (cached.error != null) {
                throw cached.error;
            }
            return cached.addresses;
        }

        try {
            List<InetAddress> resolved = lookup.lookup(normalized);
            if (resolved == null || resolved.isEmpty()) {
                UnknownHostException uhe = new UnknownHostException("Empty DNS result for host: " + normalized);
                if (negativeTtlNanos > 0) {
                    cache.put(cacheKey, new CacheEntry(null, uhe, now + negativeTtlNanos));
                }
                throw uhe;
            }
            List<InetAddress> immutable = Collections.unmodifiableList(new ArrayList<>(resolved));
            if (positiveTtlNanos > 0) {
                cache.put(cacheKey, new CacheEntry(immutable, null, now + positiveTtlNanos));
            }
            return immutable;
        } catch (UnknownHostException e) {
            if (negativeTtlNanos > 0) {
                cache.put(cacheKey, new CacheEntry(null, e, now + negativeTtlNanos));
            }
            throw e;
        }
    }

    /**
     * Resolve the next socket address in round-robin order when {@code host} maps to multiple IPs.
     */
    public InetSocketAddress resolveNext(String host, int port) throws UnknownHostException {
        List<InetAddress> all = resolveAll(host);
        if (all.size() == 1) {
            return new InetSocketAddress(all.get(0), port);
        }
        String key = DnsResolver.normalizeHost(host).toLowerCase(Locale.ROOT);
        AtomicInteger counter = rrCounters.computeIfAbsent(key, k -> new AtomicInteger(0));
        int idx = (counter.getAndIncrement() & Integer.MAX_VALUE) % all.size();
        return new InetSocketAddress(all.get(idx), port);
    }

    @Override
    public void invalidate(String host) {
        String normalized = DnsResolver.normalizeHost(host);
        if (!normalized.isEmpty()) {
            cache.remove(normalized.toLowerCase(Locale.ROOT));
        }
    }

    @Override
    public void invalidateAll() {
        cache.clear();
        rrCounters.clear();
    }

    public int cacheSize() {
        return cache.size();
    }

    private static InetAddress parseIpLiteral(String normalized) {
        if (NetUtil.isValidIpV4Address(normalized)) {
            byte[] bytes = NetUtil.createByteArrayFromIpAddressString(normalized);
            if (bytes != null) {
                try {
                    return InetAddress.getByAddress(normalized, bytes);
                } catch (UnknownHostException ignored) {
                }
            }
        } else if (NetUtil.isValidIpV6Address(normalized)) {
            return NetUtil.getByName(normalized);
        }
        return null;
    }
}
