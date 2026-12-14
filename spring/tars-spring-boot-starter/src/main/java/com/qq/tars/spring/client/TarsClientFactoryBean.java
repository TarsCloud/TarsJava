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
package com.qq.tars.spring.client;

import com.qq.tars.client.Communicator;
import com.qq.tars.client.ServantProxyConfig;
import com.qq.tars.common.util.Constants;
import com.qq.tars.rpc.protocol.tars.TarsProxyDescriptor;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.FactoryBean;

import java.util.Objects;

/**
 * Zero-reflection Spring {@link FactoryBean} for exposing a {@code tarsc}-generated static
 * Tars client proxy as a first-class Spring bean suitable for constructor injection and GraalVM
 * Native Image.
 *
 * <pre>{@code
 * @Bean
 * TarsClientFactoryBean<HelloPrx> helloPrx(Communicator communicator) {
 *     return new TarsClientFactoryBean<>(communicator, HelloPrx.PROXY, "TestApp.HelloServer.HelloObj@tcp -h 127.0.0.1 -p 18080");
 * }
 * }</pre>
 *
 * @param <T> generated Tars proxy interface type ({@code *Prx})
 */
public class TarsClientFactoryBean<T> implements FactoryBean<T>, BeanFactoryAware {

    private final TarsProxyDescriptor<T> descriptor;
    private final String objName;
    private final ServantProxyConfig explicitConfig;
    private Communicator communicator;
    private BeanFactory beanFactory;

    private String setDivision = "";
    private boolean enableSet = false;
    private int connections = Constants.DEFAULT_CONNECTION;
    private int connectTimeout = Constants.DEFAULT_CONNECTION_TIMEOUT;
    private int syncTimeout = Constants.DEFAULT_SYNC_TIME;
    private int asyncTimeout = Constants.DEFAULT_ASYNC_TIME;
    private boolean tcpNoDelay = true;
    private String charsetName = Constants.DEFAULT_CHARSET_STRING;

    private volatile T cachedProxy;

    public TarsClientFactoryBean(TarsProxyDescriptor<T> descriptor, String objName) {
        this(null, descriptor, objName, null);
    }

    public TarsClientFactoryBean(Communicator communicator, TarsProxyDescriptor<T> descriptor, String objName) {
        this(communicator, descriptor, objName, null);
    }

    public TarsClientFactoryBean(Communicator communicator, TarsProxyDescriptor<T> descriptor, ServantProxyConfig config) {
        this(communicator, descriptor, config != null ? config.getObjectName() : null, config);
    }

    private TarsClientFactoryBean(
            Communicator communicator,
            TarsProxyDescriptor<T> descriptor,
            String objName,
            ServantProxyConfig explicitConfig) {
        this.communicator = communicator;
        this.descriptor = Objects.requireNonNull(descriptor, "descriptor");
        this.objName = objName;
        this.explicitConfig = explicitConfig;
    }

    @Override
    public void setBeanFactory(BeanFactory beanFactory) throws BeansException {
        this.beanFactory = beanFactory;
    }

    public TarsClientFactoryBean<T> setCommunicator(Communicator communicator) {
        this.communicator = communicator;
        return this;
    }

    public TarsClientFactoryBean<T> setSetDivision(String setDivision) {
        this.setDivision = setDivision;
        return this;
    }

    public TarsClientFactoryBean<T> setEnableSet(boolean enableSet) {
        this.enableSet = enableSet;
        return this;
    }

    public TarsClientFactoryBean<T> setConnections(int connections) {
        this.connections = connections;
        return this;
    }

    public TarsClientFactoryBean<T> setConnectTimeout(int connectTimeout) {
        this.connectTimeout = connectTimeout;
        return this;
    }

    public TarsClientFactoryBean<T> setSyncTimeout(int syncTimeout) {
        this.syncTimeout = syncTimeout;
        return this;
    }

    public TarsClientFactoryBean<T> setAsyncTimeout(int asyncTimeout) {
        this.asyncTimeout = asyncTimeout;
        return this;
    }

    public TarsClientFactoryBean<T> setTcpNoDelay(boolean tcpNoDelay) {
        this.tcpNoDelay = tcpNoDelay;
        return this;
    }

    public TarsClientFactoryBean<T> setCharsetName(String charsetName) {
        this.charsetName = charsetName;
        return this;
    }

    @Override
    public T getObject() {
        T proxy = this.cachedProxy;
        if (proxy == null) {
            synchronized (this) {
                proxy = this.cachedProxy;
                if (proxy == null) {
                    Communicator comm = this.communicator != null
                            ? this.communicator
                            : TarsClientSupport.resolveCommunicator(this.beanFactory);
                    if (this.explicitConfig != null) {
                        proxy = TarsClientSupport.createClient(comm, this.descriptor, this.explicitConfig);
                    } else {
                        String resolvedObjName = TarsClientSupport.resolvePlaceholders(this.beanFactory, this.objName);
                        String resolvedSetDiv = TarsClientSupport.resolvePlaceholders(this.beanFactory, this.setDivision);
                        String resolvedCharset = TarsClientSupport.resolvePlaceholders(this.beanFactory, this.charsetName);
                        proxy = TarsClientSupport.createClient(
                                comm,
                                this.descriptor,
                                resolvedObjName,
                                resolvedSetDiv,
                                this.enableSet,
                                this.connections,
                                this.connectTimeout,
                                this.syncTimeout,
                                this.asyncTimeout,
                                this.tcpNoDelay,
                                resolvedCharset);
                    }
                    this.cachedProxy = proxy;
                }
            }
        }
        return proxy;
    }

    @Override
    public Class<T> getObjectType() {
        return descriptor.apiClass();
    }

    @Override
    public boolean isSingleton() {
        return true;
    }
}
