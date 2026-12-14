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

import com.qq.tars.client.Communicator;
import com.qq.tars.client.ServantProxy;
import com.qq.tars.common.support.Holder;
import com.qq.tars.example.spring.nativespring.GreetingRequest;
import com.qq.tars.example.spring.nativespring.GreetingResponse;
import com.qq.tars.example.spring.nativespring.HelloPrx;
import com.qq.tars.spring.client.TarsClientSupport;
import com.qq.tars.spring.server.TarsSpringServerLifecycle;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = NativeSpringServerApplication.class,
        properties = {
                "tars.host=127.0.0.1",
                "tars.port=0",
                "tars.keep-alive=false"
        })
class NativeSpringServerApplicationTest {

    @Autowired
    private TarsSpringServerLifecycle lifecycle;

    @Autowired
    private Communicator communicator;

    @Autowired
    private GreetingService greetingService;

    @Test
    void testNativeSpringServerEndToEndRpc() throws Exception {
        assertThat(lifecycle.isRunning()).isTrue();
        int port = lifecycle.getBoundPort();
        assertThat(port).isGreaterThan(0);

        String endpoint = "TestApp.NativeSpringServer.HelloObj@tcp -h 127.0.0.1 -p " + port + " -t 5000";
        HelloPrx prx = TarsClientSupport.createClient(communicator, HelloPrx.PROXY, endpoint);
        try {
            ((ServantProxy) prx).tars_ping();
            assertThat(prx.hello(42, "boot4"))
                    .isEqualTo("Hello from Spring Boot 4 Native Tars: no=42, name=boot4");

            GreetingRequest req = new GreetingRequest();
            req.setId(7);
            req.setName("graal");
            req.setTags(List.of("spring-boot-4", "aot"));
            req.setAttributes(Map.of("env", "test"));

            GreetingResponse resp = prx.greet(req);
            assertThat(resp.getCode()).isEqualTo(0);
            assertThat(resp.getMessage()).isEqualTo("greet:7:graal:tags=2");
            assertThat(resp.getMetadata()).containsEntry("env", "test");

            Holder<Integer> sum = new Holder<>();
            Holder<String> detail = new Holder<>();
            int product = prx.compute(6, 7, sum, detail);
            assertThat(product).isEqualTo(42);
            assertThat(sum.getValue()).isEqualTo(13);
            assertThat(detail.getValue()).isEqualTo("6+7=13");

            int beforePing = greetingService.getPingCount();
            prx.pingOnly("alive");
            assertThat(greetingService.getPingCount()).isEqualTo(beforePing + 1);

            assertThat(prx.promise_hello(99, "async").get(3, TimeUnit.SECONDS))
                    .isEqualTo("Hello from Spring Boot 4 Native Tars: no=99, name=async");
        } finally {
            ((ServantProxy) prx).destroy();
        }
    }
}
