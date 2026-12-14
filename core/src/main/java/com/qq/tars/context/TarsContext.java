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
package com.qq.tars.context;

import com.qq.tars.client.rpc.Request;
import com.qq.tars.client.rpc.Response;
import io.netty.channel.Channel;
import io.netty.util.concurrent.FastThreadLocal;
import io.netty.util.concurrent.FastThreadLocalThread;

import java.util.HashMap;
import java.util.Map;

public final class TarsContext {

    public static final class Key<T> {
        private final String name;
        private final int slot;

        private Key(String name, int slot) {
            this.name = name;
            this.slot = slot;
        }

        public static <T> Key<T> named(String name) {
            return new Key<>(name, -1);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    // Dyeing keys
    public static final Key<Boolean> DYEING = new Key<>("dyeing", 0);
    public static final Key<String> DYEING_KEY = new Key<>("dyeingKey", 1);
    public static final Key<String> DYEING_FILENAME = new Key<>("dyeFileName", 2);

    // Request processing keys
    public static final Key<Request> REQUEST = new Key<>("request", 3);
    public static final Key<Response> RESPONSE = new Key<>("response", 4);
    public static final Key<String> SERVANT_NAME = new Key<>("servantName", 5);
    public static final Key<Channel> CHANNEL = new Key<>("channel", 6);

    private static final FastThreadLocal<TarsContext> CURRENT = new FastThreadLocal<TarsContext>() {
        @Override
        protected TarsContext initialValue() {
            return new TarsContext();
        }
    };

    private boolean active;
    private Boolean dyeing;
    private String dyeingKey;
    private String dyeingFilename;
    private Request request;
    private Response response;
    private String servantName;
    private Channel channel;
    private Map<Key<?>, Object> overflow;

    public static TarsContext current() {
        TarsContext ctx = CURRENT.get();
        ctx.active = true;
        return ctx;
    }

    /**
     * Return the current thread's {@link TarsContext} if active, or {@code null} without allocating one.
     */
    public static TarsContext peek() {
        TarsContext ctx = CURRENT.getIfExists();
        return (ctx != null && ctx.active) ? ctx : null;
    }

    /**
     * Return {@code true} if the current thread has an active {@link TarsContext}.
     */
    public static boolean hasCurrent() {
        TarsContext ctx = CURRENT.getIfExists();
        return ctx != null && ctx.active;
    }

    public static void release() {
        TarsContext ctx = CURRENT.getIfExists();
        if (ctx != null) {
            ctx.reset();
            if (!(Thread.currentThread() instanceof FastThreadLocalThread)) {
                CURRENT.remove();
            }
        }
    }

    private void reset() {
        this.active = false;
        this.dyeing = null;
        this.dyeingKey = null;
        this.dyeingFilename = null;
        this.request = null;
        this.response = null;
        this.servantName = null;
        this.channel = null;
        this.overflow = null;
    }

    @SuppressWarnings("unchecked")
    public <T> T get(Key<T> key) {
        if (key == null) {
            return overflow == null ? null : (T) overflow.get(null);
        }
        switch (key.slot) {
            case 0:
                return (T) dyeing;
            case 1:
                return (T) dyeingKey;
            case 2:
                return (T) dyeingFilename;
            case 3:
                return (T) request;
            case 4:
                return (T) response;
            case 5:
                return (T) servantName;
            case 6:
                return (T) channel;
            default:
                return overflow == null ? null : (T) overflow.get(key);
        }
    }

    public <T> void set(Key<T> key, T value) {
        if (key == null) {
            if (overflow == null) {
                overflow = new HashMap<>(4);
            }
            overflow.put(null, value);
            return;
        }
        switch (key.slot) {
            case 0:
                dyeing = (Boolean) value;
                return;
            case 1:
                dyeingKey = (String) value;
                return;
            case 2:
                dyeingFilename = (String) value;
                return;
            case 3:
                request = (Request) value;
                return;
            case 4:
                response = (Response) value;
                return;
            case 5:
                servantName = (String) value;
                return;
            case 6:
                channel = (Channel) value;
                return;
            default:
                if (overflow == null) {
                    overflow = new HashMap<>(4);
                }
                overflow.put(key, value);
        }
    }
}
