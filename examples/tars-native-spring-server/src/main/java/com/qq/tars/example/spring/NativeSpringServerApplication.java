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
package com.qq.tars.example.spring;

import com.qq.tars.spring.TarsSpringApplication;
import com.qq.tars.spring.config.TarsProperties;
import com.qq.tars.spring.server.TarsSpringServerLifecycle;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

/**
 * Spring Boot 4.2 + Spring Framework 7.1 Native AOT Tars RPC server example.
 *
 * <p>Requires ZERO hand-written {@code reflect-config.json} / {@code proxy-config.json}
 * and ZERO legacy {@code server.conf}. Configure port via {@code --tars.port=18080} or
 * {@code TARS_PORT=18080}, or pass {@code --config=/path/to/server.conf}.
 */
@SpringBootApplication(proxyBeanMethods = false)
public class NativeSpringServerApplication {

    public static void main(String[] args) {
        TarsSpringApplication.run(NativeSpringServerApplication.class, args);
    }

    @Bean
    ApplicationRunner tarsReadyPrinter(TarsProperties properties, TarsSpringServerLifecycle lifecycle) {
        return args -> {
            if (lifecycle.isRunning()) {
                System.out.printf(
                        "TARS_NATIVE_SPRING_SERVER_READY host=%s port=%d servants=%s%n",
                        properties.host(),
                        lifecycle.getBoundPort(),
                        lifecycle.getRegisteredServants());
                System.out.flush();
            }
        };
    }
}
