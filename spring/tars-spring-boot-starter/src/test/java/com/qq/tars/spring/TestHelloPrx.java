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
package com.qq.tars.spring;

import com.qq.tars.protocol.annotation.Servant;
import com.qq.tars.rpc.protocol.tars.AbstractTarsProxy;
import com.qq.tars.rpc.protocol.tars.TarsProxyDescriptor;
import com.qq.tars.rpc.protocol.tars.TarsProxyInvoker;

import java.util.concurrent.CompletableFuture;

@Servant
public interface TestHelloPrx {

    TarsProxyDescriptor<TestHelloPrx> PROXY =
            TarsProxyDescriptor.of(TestHelloPrx.class, TestHelloPrxProxy::new);

    String hello(int no, String name);

    CompletableFuture<String> promise_hello(int no, String name);

    final class TestHelloPrxProxy extends AbstractTarsProxy implements TestHelloPrx {

        public TestHelloPrxProxy(TarsProxyInvoker invoker) {
            super(invoker);
        }

        @Override
        public String hello(int no, String name) {
            return invoker.invokeSync(
                    "hello",
                    os -> {
                        os.write(no, 1);
                        if (name != null) {
                            os.write(name, 2);
                        }
                    },
                    is -> is.readString(0, false),
                    null);
        }

        @Override
        public CompletableFuture<String> promise_hello(int no, String name) {
            return invoker.invokePromise(
                    "hello",
                    os -> {
                        os.write(no, 1);
                        if (name != null) {
                            os.write(name, 2);
                        }
                    },
                    is -> is.readString(0, false),
                    null);
        }
    }
}
