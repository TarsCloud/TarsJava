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

import org.springframework.stereotype.Service;

import java.util.concurrent.atomic.AtomicInteger;

@Service
public class GreetingService {

    private final AtomicInteger pingCount = new AtomicInteger();

    public String formatHello(int no, String name) {
        return "Hello from Spring Boot 4 Native Tars: no=" + no + ", name=" + name;
    }

    public int recordPing(String note) {
        return pingCount.incrementAndGet();
    }

    public int getPingCount() {
        return pingCount.get();
    }
}
