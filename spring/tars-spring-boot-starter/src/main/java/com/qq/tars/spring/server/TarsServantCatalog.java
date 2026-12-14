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

import java.util.List;

/**
 * Build-time AOT catalog of {@code @TarsServant} and {@code @TarsHttpService} beans.
 *
 * <p>Populated automatically by {@link TarsServantAotProcessor} during Spring AOT processing
 * so GraalVM Native Image startup requires zero runtime annotation scanning or reflection.
 */
public final class TarsServantCatalog {

    public static final String BEAN_NAME = "tarsAotServantCatalog";

    private final List<ServantEntry> servants;
    private final List<HttpServiceEntry> httpServices;

    public TarsServantCatalog(List<ServantEntry> servants, List<HttpServiceEntry> httpServices) {
        this.servants = servants != null ? List.copyOf(servants) : List.of();
        this.httpServices = httpServices != null ? List.copyOf(httpServices) : List.of();
    }

    public List<ServantEntry> servants() {
        return servants;
    }

    public List<HttpServiceEntry> httpServices() {
        return httpServices;
    }

    public record ServantEntry(String beanName, String servantName, String host, int port) {
    }

    public record HttpServiceEntry(String beanName, String serviceName) {
    }
}
