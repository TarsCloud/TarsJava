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
package com.qq.tars.quickstart.domain;

import com.qq.tars.client.Communicator;
import com.qq.tars.client.CommunicatorConfig;
import com.qq.tars.client.CommunicatorFactory;
import com.qq.tars.client.ServantProxy;
import com.qq.tars.quickstart.client.testapp.HelloPrx;
import com.qq.tars.quickstart.client.testapp.HelloPrxCallback;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

public class Main {

    private static final Logger logger = Logger.getLogger(Main.class.getName());

    public static void main(String[] args) throws Exception {
        String objName = args != null && args.length > 0
                ? args[0]
                : "TestApp.HelloServer.HelloObj@tcp -h 127.0.0.1 -p 18601 -t 60000";

        CommunicatorConfig cfg = new CommunicatorConfig();
        Communicator communicator = CommunicatorFactory.getInstance().getCommunicator(cfg);
        HelloPrx proxy = communicator.stringToProxy(HelloPrx.PROXY, objName);
        try {
            // Synchronous call
            String ret = proxy.hello(1000, "Hello World");
            System.out.println(ret);

            // One-way call
            proxy.async_hello(null, 1000, "Hello World");

            // Asynchronous callback call (zero-reflection direct dispatch)
            CountDownLatch asyncLatch = new CountDownLatch(1);
            proxy.async_hello(new HelloPrxCallback() {

                @Override
                public void callback_expired() {
                    logger.warning("async hello expired");
                    asyncLatch.countDown();
                }

                @Override
                public void callback_exception(Throwable ex) {
                    logger.log(Level.WARNING, "async hello failed", ex);
                    asyncLatch.countDown();
                }

                @Override
                public void callback_hello(String ret) {
                    logger.log(Level.INFO, "invoke use async {0}", ret);
                    asyncLatch.countDown();
                }
            }, 1000, "Hello World");

            // CompletableFuture promise call
            String promiseRet = proxy.promise_hello(1000, "hello world").get(5, TimeUnit.SECONDS);
            logger.log(Level.INFO, "invoke use promise {0}", promiseRet);

            asyncLatch.await(5, TimeUnit.SECONDS);
        } finally {
            if (proxy instanceof ServantProxy) {
                ((ServantProxy) proxy).destroy();
            }
            communicator.shutdown();
        }
    }
}
