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

package com.qq.tars.client.rpc;

import com.qq.tars.client.ServantProxyConfig;
import com.qq.tars.client.cluster.ServantInvokerAliveChecker;
import com.qq.tars.client.cluster.ServantInvokerAliveStat;
import com.qq.tars.client.push.PushCallback;
import com.qq.tars.rpc.common.InvokeContext;
import com.qq.tars.rpc.common.Url;
import com.qq.tars.rpc.common.support.AbstractInvoker;
import com.qq.tars.support.log.LoggerFactory;

import java.util.logging.Level;
import java.util.logging.Logger;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

public abstract class ServantInvoker<T> extends AbstractInvoker<T> {
    private static final Logger logger = LoggerFactory.getClientLogger();


    protected final String objName;
    protected final ServantProxyConfig config;
    protected final RPCClient[] clients;
    protected final ServantInvokerAliveStat aliveStat;
    protected final AtomicInteger index = new AtomicInteger();
    protected final ReentrantLock destroyLock = new ReentrantLock();

    public ServantInvoker(ServantProxyConfig config, Class<T> api, Url url, RPCClient[] clients) {
        super(api, url);
        this.config = config;
        this.objName = config.getSimpleObjectName();
        this.clients = clients;
        this.aliveStat = ServantInvokerAliveChecker.get(url);
    }

    public ServantInvokerAliveStat getAliveStat() {
        return aliveStat;
    }

    protected Object doInvoke(final InvokeContext inv) throws Throwable {
        return doInvokeServant((ServantInvokeContext) inv);
    }

    protected abstract Object doInvokeServant(final ServantInvokeContext inv) throws Throwable;

    @Override
    public void setPushCallback(PushCallback callback) {
        setPushCallback(callback, 0L);
    }

    @Override
    public void setPushCallback(PushCallback callback, long keepAliveIntervalMs) {
        if (clients == null) {
            return;
        }
        for (RPCClient client : clients) {
            if (client != null) {
                client.setPushCallback(callback);
                if (callback != null && keepAliveIntervalMs > 0) {
                    client.startAutoKeepAlive(keepAliveIntervalMs);
                }
            }
        }
    }

    public void destroy() {
        if (super.isDestroyed()) {
            return;
        }
        destroyLock.lock();
        try {
            if (super.isDestroyed()) {
                return;
            }
            super.destroy();
            for (RPCClient client : clients) {
                try {
                    logger.info("try to close client " + client);
                    client.close();
                    logger.info("closed client " + client);
                } catch (Throwable t) {
                    logger.log(Level.SEVERE, "error in close " + client, t);
                }
            }
        } finally {
            destroyLock.unlock();
        }
    }
}
