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
import com.qq.tars.rpc.common.Url;

import java.util.Objects;

/**
 * Transport-layer endpoint descriptor ({@code protocol}, {@code host}, {@code port}, {@code timeoutMs}),
 * preserving unresolved hostnames for dynamic DNS resolution.
 */
public final class TransportEndpoint {
    private final String protocol;
    private final String host;
    private final int port;
    private final int timeoutMs;

    public TransportEndpoint(String protocol, String host, int port, int timeoutMs) {
        this.protocol = (protocol == null || protocol.trim().isEmpty()) ? "tcp" : protocol.trim().toLowerCase();
        this.host = DnsResolver.normalizeHost(Objects.requireNonNull(host, "host"));
        if (this.host.isEmpty()) {
            throw new IllegalArgumentException("host must not be empty");
        }
        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException("invalid port: " + port);
        }
        this.port = port;
        this.timeoutMs = timeoutMs > 0 ? timeoutMs : 3000;
    }

    public static TransportEndpoint ofTcp(String host, int port) {
        return new TransportEndpoint("tcp", host, port, 3000);
    }

    public static TransportEndpoint fromEndpoint(Endpoint endpoint) {
        Objects.requireNonNull(endpoint, "endpoint");
        return new TransportEndpoint(endpoint.type(), endpoint.host(), endpoint.port(), endpoint.timeout());
    }

    public static TransportEndpoint fromUrl(Url url) {
        Objects.requireNonNull(url, "url");
        return new TransportEndpoint("tcp", url.getHost(), url.getPort(), 3000);
    }

    /**
     * Parse {@code host:port} or {@code [ipv6]:port} into a TCP {@link TransportEndpoint}.
     */
    public static TransportEndpoint parseHostPort(String address) {
        Objects.requireNonNull(address, "address");
        String trimmed = address.trim();
        String host;
        int port;
        if (trimmed.startsWith("[")) {
            int closeBracket = trimmed.indexOf("]:");
            if (closeBracket <= 1 || closeBracket + 2 >= trimmed.length()) {
                throw new IllegalArgumentException("Invalid IPv6 host:port: " + address);
            }
            host = trimmed.substring(1, closeBracket).trim();
            port = Integer.parseInt(trimmed.substring(closeBracket + 2).trim());
        } else {
            int idx = trimmed.lastIndexOf(':');
            if (idx <= 0 || idx == trimmed.length() - 1) {
                throw new IllegalArgumentException("Invalid host:port: " + address);
            }
            host = trimmed.substring(0, idx).trim();
            port = Integer.parseInt(trimmed.substring(idx + 1).trim());
        }
        return ofTcp(host, port);
    }

    public String getProtocol() {
        return protocol;
    }

    public String getHost() {
        return host;
    }

    public int getPort() {
        return port;
    }

    public int getTimeoutMs() {
        return timeoutMs;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof TransportEndpoint)) return false;
        TransportEndpoint that = (TransportEndpoint) o;
        return port == that.port
                && Objects.equals(protocol, that.protocol)
                && Objects.equals(host, that.host);
    }

    @Override
    public int hashCode() {
        return Objects.hash(protocol, host, port);
    }

    @Override
    public String toString() {
        String hostPart = host.contains(":") ? "[" + host + "]" : host;
        return protocol + "://" + hostPart + ":" + port;
    }
}
