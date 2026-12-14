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
import com.qq.tars.protocol.tars.TarsInputStream;
import com.qq.tars.rpc.protocol.tars.TarsBodyWriter;
import com.qq.tars.rpc.protocol.tars.TarsDispatchableServant;
import com.qq.tars.rpc.protocol.tars.TarsServantDispatcher;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.rpc.protocol.tars.TarsServantResponse;

import java.nio.charset.Charset;

@Servant
public interface TestHelloServant extends TarsDispatchableServant {

    String hello(int no, String name);

    @Override
    default TarsServantDispatcher<TestHelloServant> _tarsDispatcher() {
        return _tarsDispatcher(this);
    }

    @Override
    default TarsServantDispatcher<TestHelloServant> _tarsDispatcher(Object target) {
        final TestHelloServant impl = (TestHelloServant) target;
        return new TarsServantDispatcher<>() {
            @Override
            public Class<TestHelloServant> apiClass() {
                return TestHelloServant.class;
            }

            @Override
            public TestHelloServant servantImpl() {
                return impl;
            }

            @Override
            public TarsBodyWriter dispatch(
                    TarsServantRequest request,
                    TarsInputStream bodyIn,
                    TarsServantResponse response,
                    Charset charset) {
                if (!"hello".equals(request.getFunctionName())) {
                    return TarsServantDispatcher.NO_FUNC;
                }
                int no = bodyIn.read(0, 1, false);
                String name = bodyIn.readString(2, false);
                final String ret = impl.hello(no, name);
                return os -> {
                    if (ret != null) {
                        os.write(ret, 0);
                    }
                };
            }
        };
    }
}
