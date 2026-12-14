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
package com.qq.tars.server.apps;

import com.qq.tars.common.util.StringUtils;
import com.qq.tars.rpc.protocol.tars.TarsDispatchableServant;
import com.qq.tars.rpc.protocol.tars.TarsServantDispatcher;
import com.qq.tars.server.config.ConfigurationManager;
import com.qq.tars.server.config.ServantAdapterConfig;
import com.qq.tars.server.core.TarsNativeServer;
import com.qq.tars.spring.annotation.TarsServant;
import com.qq.tars.spring.config.TarsClientProperties;
import com.qq.tars.spring.config.TarsServerProperties;
import com.qq.tars.spring.server.TarsSpringServerLifecycle;
import com.qq.tars.support.trace.spi.TraceInitializerManager;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.SmartLifecycle;
import org.springframework.core.annotation.AnnotatedElementUtils;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Spring Cloud {@link SmartLifecycle} that starts the embedded zero-reflection {@link TarsNativeServer}
 * configured from {@link TarsServerProperties} and {@link TarsClientProperties}.
 */
public class TarsStartLifecycle implements SmartLifecycle, ApplicationContextAware {

    private static final Log log = LogFactory.getLog(TarsStartLifecycle.class);

    @Autowired
    private TarsServerProperties serverProperties;

    @Autowired
    private TarsClientProperties clientProperties;

    private ApplicationContext applicationContext;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile TarsNativeServer nativeServer;

    public TarsStartLifecycle() {
    }

    @Override
    public boolean isAutoStartup() {
        return true;
    }

    @Override
    public synchronized void start() {
        if (running.get()) {
            return;
        }
        Map<String, Object> servantMap = applicationContext.getBeansWithAnnotation(TarsServant.class);
        if (servantMap.isEmpty()) {
            return;
        }
        log.info("Starting Tars Cloud Server via zero-reflection TarsNativeServer");
        serverProperties.setCommunicatorConfig(this.clientProperties);
        if (serverProperties.getServantAdapterConfMap() == null) {
            serverProperties.setServantAdapterConfMap(new LinkedHashMap<String, ServantAdapterConfig>());
        }
        ConfigurationManager.getInstance().setServerConfig(this.serverProperties);
        ConfigurationManager.getInstance().setCommunicatorConfig(this.clientProperties);
        TraceInitializerManager.getInstance().init();

        String host = StringUtils.isEmpty(serverProperties.getLocalIP()) ? "0.0.0.0" : serverProperties.getLocalIP();
        TarsNativeServer.Builder builder = TarsNativeServer.builder()
                .serverConfig(serverProperties)
                .app(serverProperties.getApplication())
                .server(serverProperties.getServerName())
                .bind(host, serverProperties.getPort())
                .shutdownHook(false);

        for (Map.Entry<String, Object> entry : servantMap.entrySet()) {
            Object bean = entry.getValue();
            if (!(bean instanceof TarsDispatchableServant dispatchable)) {
                throw new IllegalStateException(
                        "[TARS] Servant bean '" + entry.getKey()
                                + "' must implement a tarsc-generated *Servant interface extending TarsDispatchableServant");
            }
            Class<?> targetClass = AopUtils.getTargetClass(bean);
            TarsServant ann = AnnotatedElementUtils.findMergedAnnotation(targetClass, TarsServant.class);
            String rawName = ann != null && !StringUtils.isEmpty(ann.value()) ? ann.value() : (ann != null ? ann.name() : "");
            if (StringUtils.isEmpty(rawName)) {
                throw new IllegalStateException("[TARS] @TarsServant name is empty on bean '" + entry.getKey() + "'");
            }
            String fullObjName = TarsSpringServerLifecycle.qualifyObjName(
                    rawName, serverProperties.getApplication(), serverProperties.getServerName());
            TarsServantDispatcher<?> dispatcher = dispatchable._tarsDispatcher(bean);
            builder.servant(fullObjName, dispatcher);
        }

        this.nativeServer = builder.build().start();
        this.running.set(true);
    }

    @Override
    public synchronized void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        TarsNativeServer current = this.nativeServer;
        this.nativeServer = null;
        if (current != null) {
            current.stop();
        }
    }

    @Override
    public boolean isRunning() {
        return this.running.get();
    }

    @Override
    public int getPhase() {
        return 0;
    }

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        this.applicationContext = applicationContext;
    }
}
