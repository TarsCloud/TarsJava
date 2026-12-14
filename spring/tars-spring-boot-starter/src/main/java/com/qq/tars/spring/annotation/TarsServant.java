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
package com.qq.tars.spring.annotation;

import org.springframework.core.annotation.AliasFor;
import org.springframework.stereotype.Component;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a Spring bean implementing a {@code tarsc}-generated {@code *Servant} interface
 * (extending {@link com.qq.tars.rpc.protocol.tars.TarsDispatchableServant}) to be exported
 * by the embedded Tars RPC server with zero runtime reflection.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Component
public @interface TarsServant {

    /**
     * Servant object name, either short (e.g. {@code "HelloObj"}) or fully qualified
     * (e.g. {@code "TestApp.HelloServer.HelloObj"}).
     */
    @AliasFor("name")
    String value() default "";

    /**
     * Alias for {@link #value()}.
     */
    @AliasFor("value")
    String name() default "";

    /**
     * Optional per-servant listening port override. Defaults to {@code -1} (uses {@code tars.port}
     * or the adapter endpoint from {@code server.conf}).
     */
    int port() default -1;

    /**
     * Optional per-servant bind host override. Empty uses {@code tars.host}.
     */
    String host() default "";
}
