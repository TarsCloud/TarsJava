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

package com.qq.tars.client;

import com.qq.tars.rpc.common.LoadBalance;
import com.qq.tars.rpc.common.ProtocolInvoker;
import com.qq.tars.rpc.protocol.tars.TarsProxyDescriptor;

import java.util.Iterator;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

class ServantProxyFactory {

    private final ReentrantLock lock = new ReentrantLock();
    private final ConcurrentHashMap<String, Object> cache = new ConcurrentHashMap<>();

    private final Communicator communicator;

    public ServantProxyFactory(Communicator communicator) {
        this.communicator = communicator;
    }

    @SuppressWarnings("unchecked")
    public <T> T getServantProxy(TarsProxyDescriptor<T> descriptor, String objName, String setDivision,
                                 ServantProxyConfig servantProxyConfig, LoadBalance<T> loadBalance,
                                 ProtocolInvoker<T> protocolInvoker) {
        Class<T> clazz = descriptor.apiClass();
        String key = setDivision != null
                ? clazz.getName() + ":" + objName + ":" + setDivision
                : clazz.getName() + ":" + objName;
        Object proxy = cache.get(key);
        if (proxy == null) {
            lock.lock();
            try {
                proxy = cache.get(key);
                if (proxy == null) {
                    ObjectProxy<T> objectProxy = communicator.getObjectProxyFactory().getObjectProxy(
                            clazz, objName, setDivision, servantProxyConfig, loadBalance, protocolInvoker);
                    T created = descriptor.factory().create(objectProxy);
                    cache.put(key, created);
                    proxy = created;
                }
            } finally {
                lock.unlock();
            }
        }
        return (T) proxy;
    }

    public Iterator<Object> getProxyIterator() {
        return cache.values().iterator();
    }
}
