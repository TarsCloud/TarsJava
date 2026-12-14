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
package com.qq.tars.spring.server;

import com.qq.tars.common.Filter;
import com.qq.tars.common.FilterKind;

import java.util.Objects;

/**
 * Typed registration pairing a Tars {@link Filter} bean with its {@link FilterKind}.
 */
public record TarsFilterRegistration(FilterKind kind, Filter filter) {

    public TarsFilterRegistration {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(filter, "filter");
    }

    public static TarsFilterRegistration server(Filter filter) {
        return new TarsFilterRegistration(FilterKind.SERVER, filter);
    }

    public static TarsFilterRegistration client(Filter filter) {
        return new TarsFilterRegistration(FilterKind.CLIENT, filter);
    }

    public static TarsFilterRegistration callback(Filter filter) {
        return new TarsFilterRegistration(FilterKind.CALLBACK, filter);
    }
}
