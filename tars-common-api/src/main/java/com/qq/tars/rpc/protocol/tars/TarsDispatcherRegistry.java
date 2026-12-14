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
package com.qq.tars.rpc.protocol.tars;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lightweight zero-reflection registry mapping servant object names to their static
 * {@link TarsServantDispatcher} instances.
 */
public final class TarsDispatcherRegistry {

    private static final TarsDispatcherRegistry INSTANCE = new TarsDispatcherRegistry();

    private final ConcurrentHashMap<String, TarsServantDispatcher<?>> dispatchers = new ConcurrentHashMap<>();

    private TarsDispatcherRegistry() {
    }

    public static TarsDispatcherRegistry getInstance() {
        return INSTANCE;
    }

    public void register(String servantName, TarsServantDispatcher<?> dispatcher) {
        Objects.requireNonNull(servantName, "servantName");
        Objects.requireNonNull(dispatcher, "dispatcher");
        dispatchers.put(servantName, dispatcher);
    }

    public void register(String servantName, TarsDispatchableServant servant) {
        Objects.requireNonNull(servant, "servant");
        register(servantName, servant._tarsDispatcher());
    }

    public TarsServantDispatcher<?> get(String servantName) {
        return servantName != null ? dispatchers.get(servantName) : null;
    }

    public TarsServantDispatcher<?> remove(String servantName) {
        return servantName != null ? dispatchers.remove(servantName) : null;
    }

    public void clear() {
        dispatchers.clear();
    }
}
