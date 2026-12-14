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

/**
 * Static descriptor pairing a Tars proxy interface {@code Class<T>} with its zero-reflection
 * {@link TarsProxyFactory}. Generated {@code *Prx} interfaces expose a {@code PROXY} constant of this type.
 *
 * @param <T> client proxy interface type
 */
public final class TarsProxyDescriptor<T> {

    private final Class<T> apiClass;
    private final TarsProxyFactory<T> factory;

    private TarsProxyDescriptor(Class<T> apiClass, TarsProxyFactory<T> factory) {
        this.apiClass = Objects.requireNonNull(apiClass, "apiClass");
        this.factory = Objects.requireNonNull(factory, "factory");
    }

    public static <T> TarsProxyDescriptor<T> of(Class<T> apiClass, TarsProxyFactory<T> factory) {
        TarsProxyDescriptor<T> descriptor = new TarsProxyDescriptor<>(apiClass, factory);
        TarsProxyRegistry.getInstance().register(descriptor);
        return descriptor;
    }

    public Class<T> apiClass() {
        return apiClass;
    }

    public TarsProxyFactory<T> factory() {
        return factory;
    }
}
