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

import com.qq.tars.common.support.Holder;
import com.qq.tars.example.spring.nativespring.GreetingRequest;
import com.qq.tars.example.spring.nativespring.GreetingResponse;
import com.qq.tars.example.spring.nativespring.HelloServant;
import com.qq.tars.spring.annotation.TarsServant;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Zero-reflection {@link TarsServant} bean implementing the {@code tarsc}-generated
 * {@link HelloServant} interface with standard Spring constructor dependency injection.
 */
@TarsServant("HelloObj")
public class HelloServantImpl implements HelloServant {

    private final GreetingService greetingService;

    public HelloServantImpl(GreetingService greetingService) {
        this.greetingService = greetingService;
    }

    @Override
    public String hello(int no, String name) {
        return greetingService.formatHello(no, name);
    }

    @Override
    public GreetingResponse greet(GreetingRequest req) {
        GreetingResponse resp = new GreetingResponse();
        resp.setCode(0);
        int tagCount = req.getTags() != null ? req.getTags().size() : 0;
        resp.setMessage("greet:" + req.getId() + ":" + req.getName() + ":tags=" + tagCount);
        resp.setTimestamp(System.currentTimeMillis());
        Map<String, String> meta = new LinkedHashMap<>();
        if (req.getAttributes() != null) {
            meta.putAll(req.getAttributes());
        }
        meta.put("runtime", System.getProperty("org.graalvm.nativeimage.imagecode") != null ? "native" : "jvm");
        resp.setMetadata(meta);
        return resp;
    }

    @Override
    public int compute(int a, int b, Holder<Integer> sum, Holder<String> detail) {
        int total = a + b;
        sum.setValue(total);
        detail.setValue(a + "+" + b + "=" + total);
        return a * b;
    }

    @Override
    public void pingOnly(String note) {
        greetingService.recordPing(note);
    }
}
