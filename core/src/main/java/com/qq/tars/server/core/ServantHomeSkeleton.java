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

package com.qq.tars.server.core;

import com.qq.tars.protocol.tars.TarsInputStream;
import com.qq.tars.rpc.protocol.tars.TarsBodyWriter;
import com.qq.tars.rpc.protocol.tars.TarsDispatchableServant;
import com.qq.tars.rpc.protocol.tars.TarsServantDispatcher;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.rpc.protocol.tars.TarsServantResponse;

import java.nio.charset.Charset;
import java.util.Objects;

public class ServantHomeSkeleton extends AppService {

    private final String name;
    private final Object servantImpl;
    private final Class<?> apiClass;
    private final TarsServantDispatcher<?> dispatcher;
    private AppContext appContext;

    public ServantHomeSkeleton(String name, TarsServantDispatcher<?> dispatcher) {
        this(name, dispatcher, -1);
    }

    public ServantHomeSkeleton(String name, TarsServantDispatcher<?> dispatcher, int loadLimit) {
        this.name = Objects.requireNonNull(name, "name");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        this.servantImpl = dispatcher.servantImpl();
        this.apiClass = dispatcher.apiClass();
    }

    public ServantHomeSkeleton(String name, TarsDispatchableServant servant) {
        this(name, servant, -1);
    }

    public ServantHomeSkeleton(String name, TarsDispatchableServant servant, int loadLimit) {
        this(name, Objects.requireNonNull(servant, "servant")._tarsDispatcher(servant), loadLimit);
    }

    public ServantHomeSkeleton(String name, Object servantImpl, Class<?> apiClass, int loadLimit) {
        this.name = Objects.requireNonNull(name, "name");
        Objects.requireNonNull(servantImpl, "servantImpl");
        if (servantImpl instanceof TarsServantDispatcher<?>) {
            this.dispatcher = (TarsServantDispatcher<?>) servantImpl;
            this.servantImpl = this.dispatcher.servantImpl();
            this.apiClass = apiClass != null ? apiClass : this.dispatcher.apiClass();
        } else if (servantImpl instanceof TarsDispatchableServant) {
            this.dispatcher = ((TarsDispatchableServant) servantImpl)._tarsDispatcher(servantImpl);
            this.servantImpl = servantImpl;
            this.apiClass = apiClass != null ? apiClass : this.dispatcher.apiClass();
        } else {
            throw new IllegalArgumentException(
                    "Servant '" + name + "' (" + servantImpl.getClass().getName()
                            + ") must implement TarsDispatchableServant or provide a TarsServantDispatcher.");
        }
    }

    public Object getServant() {
        return servantImpl;
    }

    public TarsServantDispatcher<?> getDispatcher() {
        return dispatcher;
    }

    public TarsBodyWriter dispatch(TarsServantRequest request, TarsInputStream bodyIn,
                                   TarsServantResponse response, Charset charset) throws Throwable {
        try {
            preInvokeCapHomeSkeleton();
            return dispatcher.dispatch(request, bodyIn, response, charset);
        } finally {
            Context<?, ?> context = ContextManager.getContext();
            if (context == null || !context.response().isAsyncMode()) {
                postInvokeCapHomeSkeleton();
            }
        }
    }

    public void preInvokeCapHomeSkeleton() {
    }

    public void postInvokeCapHomeSkeleton() {
    }

    public Class<?> getApiClass() {
        return this.apiClass;
    }

    public String name() {
        return this.name;
    }

    public void setAppContext(AppContext context) {
        appContext = context;
    }

    public AppContext getAppContext() {
        return appContext;
    }
}
