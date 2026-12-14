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

import com.qq.tars.common.util.Constants;

import java.nio.charset.Charset;
import java.util.Objects;

/**
 * Unified transport configuration for Netty clients and servers, including DNS resolution settings.
 */
public final class TransportConfig {

    private final int connectTimeoutMs;
    private final int idleTimeoutMs;
    private final boolean tcpNoDelay;
    private final boolean keepAlive;
    private final boolean reuseAddress;
    private final int bossThreads;
    private final int ioThreads;
    private final Charset charset;
    private final DnsResolver dnsResolver;

    private TransportConfig(Builder builder) {
        this.connectTimeoutMs = builder.connectTimeoutMs;
        this.idleTimeoutMs = builder.idleTimeoutMs;
        this.tcpNoDelay = builder.tcpNoDelay;
        this.keepAlive = builder.keepAlive;
        this.reuseAddress = builder.reuseAddress;
        this.bossThreads = builder.bossThreads;
        this.ioThreads = builder.ioThreads;
        this.charset = builder.charset;
        this.dnsResolver = builder.dnsResolver;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static TransportConfig defaults() {
        return builder().build();
    }

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public int getIdleTimeoutMs() {
        return idleTimeoutMs;
    }

    public boolean isTcpNoDelay() {
        return tcpNoDelay;
    }

    public boolean isKeepAlive() {
        return keepAlive;
    }

    public boolean isReuseAddress() {
        return reuseAddress;
    }

    public int getBossThreads() {
        return bossThreads;
    }

    public int getIoThreads() {
        return ioThreads;
    }

    public Charset getCharset() {
        return charset;
    }

    public DnsResolver getDnsResolver() {
        return dnsResolver;
    }

    public static final class Builder {
        private int connectTimeoutMs = Constants.DEFAULT_CONNECTION_TIMEOUT;
        private int idleTimeoutMs = 60_000;
        private boolean tcpNoDelay = true;
        private boolean keepAlive = true;
        private boolean reuseAddress = true;
        private int bossThreads = 1;
        private int ioThreads = Constants.DEFAULT_CORE_POOL_SIZE;
        private Charset charset = Constants.DEFAULT_CHARSET;
        private DnsResolver dnsResolver = null;

        public Builder connectTimeoutMs(int connectTimeoutMs) {
            if (connectTimeoutMs > 0) {
                this.connectTimeoutMs = connectTimeoutMs;
            }
            return this;
        }

        public Builder idleTimeoutMs(int idleTimeoutMs) {
            this.idleTimeoutMs = Math.max(0, idleTimeoutMs);
            return this;
        }

        public Builder tcpNoDelay(boolean tcpNoDelay) {
            this.tcpNoDelay = tcpNoDelay;
            return this;
        }

        public Builder keepAlive(boolean keepAlive) {
            this.keepAlive = keepAlive;
            return this;
        }

        public Builder reuseAddress(boolean reuseAddress) {
            this.reuseAddress = reuseAddress;
            return this;
        }

        public Builder bossThreads(int bossThreads) {
            if (bossThreads > 0) {
                this.bossThreads = bossThreads;
            }
            return this;
        }

        public Builder ioThreads(int ioThreads) {
            if (ioThreads > 0) {
                this.ioThreads = ioThreads;
            }
            return this;
        }

        public Builder charset(Charset charset) {
            this.charset = Objects.requireNonNull(charset, "charset");
            return this;
        }

        public Builder dnsResolver(DnsResolver dnsResolver) {
            this.dnsResolver = dnsResolver;
            return this;
        }

        public TransportConfig build() {
            return new TransportConfig(this);
        }
    }
}
