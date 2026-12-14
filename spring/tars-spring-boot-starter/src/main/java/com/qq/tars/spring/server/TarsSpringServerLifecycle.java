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
package com.qq.tars.spring.server;

import com.qq.tars.client.Communicator;
import com.qq.tars.client.CommunicatorConfig;
import com.qq.tars.common.Filter;
import com.qq.tars.common.FilterKind;
import com.qq.tars.common.util.Config;
import com.qq.tars.rpc.protocol.tars.TarsDispatchableServant;
import com.qq.tars.rpc.protocol.tars.TarsServantDispatcher;
import com.qq.tars.server.apps.DefaultAppContextEvent;
import com.qq.tars.server.apps.DefaultAppServantEvent;
import com.qq.tars.server.config.ServerConfig;
import com.qq.tars.server.core.AppContext;
import com.qq.tars.server.core.AppContextListener;
import com.qq.tars.server.core.ServantHomeSkeleton;
import com.qq.tars.server.core.TarsNativeServer;
import com.qq.tars.spring.annotation.TarsServant;
import com.qq.tars.spring.config.TarsProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Spring {@link SmartLifecycle} managing the embedded zero-reflection {@link TarsNativeServer}.
 *
 * <p>Discovers {@link TarsServant} beans (from {@link TarsServantCatalog} in AOT / Native Image
 * mode with zero reflection, or via {@link ApplicationContext} in JVM mode), binds each directly
 * via {@code ((TarsDispatchableServant) bean)._tarsDispatcher(bean)}, wires {@link Filter} and
 * {@link AppContextListener} beans, and supports running either as a standalone non-web Tars RPC
 * server or alongside Spring WebMVC.
 */
public class TarsSpringServerLifecycle implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(TarsSpringServerLifecycle.class);

    public static final int DEFAULT_PHASE = Integer.MAX_VALUE - 1000;

    private final ApplicationContext applicationContext;
    private final TarsProperties properties;
    private final Environment environment;
    private final Communicator communicator;
    private final ObjectProvider<TarsServantCatalog> aotCatalogProvider;
    private final ObjectProvider<TarsServerCustomizer> customizersProvider;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile TarsNativeServer server;
    private volatile CountDownLatch keepAliveLatch;
    private volatile Thread keepAliveThread;
    private volatile List<String> registeredServants = List.of();

    public TarsSpringServerLifecycle(
            ApplicationContext applicationContext,
            TarsProperties properties,
            Environment environment,
            Communicator communicator,
            ObjectProvider<TarsServantCatalog> aotCatalogProvider,
            ObjectProvider<TarsServerCustomizer> customizersProvider) {
        this.applicationContext = applicationContext;
        this.properties = properties;
        this.environment = environment;
        this.communicator = communicator;
        this.aotCatalogProvider = aotCatalogProvider;
        this.customizersProvider = customizersProvider;
    }

    @Override
    public synchronized void start() {
        if (running.get()) {
            return;
        }
        List<TarsServantCatalog.ServantEntry> servantEntries = discoverServants();
        List<TarsServerCustomizer> customizers = customizersProvider.orderedStream().toList();
        if (servantEntries.isEmpty()
                && customizers.isEmpty()
                && !Boolean.TRUE.equals(properties.startWithoutServants())) {
            log.debug("[TARS] No @TarsServant beans discovered; skipping embedded TarsNativeServer startup.");
            return;
        }

        TarsNativeServer.Builder builder = TarsNativeServer.builder()
                .shutdownHook(false)
                .timeoutMs(properties.timeoutMs());

        String effectiveApp = properties.app();
        String effectiveServer = properties.server();

        String configFile = resolveConfigFile(properties, environment);
        if (StringUtils.hasText(configFile)) {
            ServerConfig loaded = loadServerConfig(configFile, communicator);
            if (StringUtils.hasText(loaded.getApplication())) {
                effectiveApp = loaded.getApplication();
            }
            if (StringUtils.hasText(loaded.getServerName())) {
                effectiveServer = loaded.getServerName();
            }
            builder.serverConfig(loaded);
        } else {
            ServerConfig cfg = new ServerConfig();
            cfg.setApplication(effectiveApp);
            cfg.setServerName(effectiveServer);
            cfg.setLocalIP(properties.host());
            CommunicatorConfig commCfg = communicator != null && communicator.getCommunicatorConfig() != null
                    ? communicator.getCommunicatorConfig()
                    : properties.toCommunicatorConfig();
            cfg.setCommunicatorConfig(commCfg);
            builder.serverConfig(cfg)
                    .app(effectiveApp)
                    .server(effectiveServer)
                    .bind(properties.host(), properties.port());
            if (properties.adminPort() >= 0) {
                builder.adminBind(properties.adminHost(), properties.adminPort());
            } else if (Boolean.TRUE.equals(properties.adminEnabled())) {
                builder.enableAdmin(true);
            }
        }

        List<String> boundNames = new ArrayList<>(servantEntries.size());
        for (TarsServantCatalog.ServantEntry entry : servantEntries) {
            Object bean = applicationContext.getBean(entry.beanName());
            if (!(bean instanceof TarsDispatchableServant dispatchable)) {
                throw new IllegalStateException(
                        "[TARS] Bean '" + entry.beanName() + "' (" + bean.getClass().getName()
                                + ") is annotated with @TarsServant but does not implement TarsDispatchableServant. "
                                + "Ensure the servant interface is generated by tarsc.");
            }
            if (!StringUtils.hasText(entry.servantName())) {
                throw new IllegalStateException(
                        "[TARS] @TarsServant value/name must not be empty on bean '" + entry.beanName() + "'");
            }
            String fullObjName = qualifyObjName(entry.servantName(), effectiveApp, effectiveServer);
            TarsServantDispatcher<?> dispatcher = dispatchable._tarsDispatcher(bean);
            if (entry.port() >= 0 || StringUtils.hasText(entry.host())) {
                String bindHost = StringUtils.hasText(entry.host()) ? entry.host() : properties.host();
                int bindPort = entry.port() >= 0 ? entry.port() : properties.port();
                builder.servant(fullObjName, bindHost, bindPort, dispatcher);
            } else {
                builder.servant(fullObjName, dispatcher);
            }
            boundNames.add(fullObjName);
        }

        registerFilters(builder);

        for (TarsServerCustomizer customizer : customizers) {
            customizer.customize(builder);
        }

        TarsNativeServer nativeServer = builder.build().start();
        this.server = nativeServer;
        this.registeredServants = Collections.unmodifiableList(boundNames);
        this.running.set(true);

        notifyListeners(nativeServer, boundNames);

        if (Boolean.TRUE.equals(properties.keepAlive())) {
            startKeepAliveThread();
        }

        log.info(
                "[TARS] Embedded TarsNativeServer started on {}:{} (app={}, server={}, servants={})",
                properties.host(),
                nativeServer.getBoundPort(),
                effectiveApp,
                effectiveServer,
                boundNames);
    }

    @Override
    public synchronized void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        TarsNativeServer current = this.server;
        this.server = null;
        if (current != null) {
            try {
                current.stop();
            } catch (Throwable t) {
                log.warn("[TARS] Error stopping embedded TarsNativeServer", t);
            }
        }
        stopKeepAliveThread();
        log.info("[TARS] Embedded TarsNativeServer stopped.");
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public int getPhase() {
        return DEFAULT_PHASE;
    }

    public TarsNativeServer getServer() {
        return server;
    }

    public int getBoundPort() {
        TarsNativeServer current = this.server;
        return current != null ? current.getBoundPort() : -1;
    }

    public int getBoundPort(String objName) {
        TarsNativeServer current = this.server;
        return current != null ? current.getBoundPort(objName) : -1;
    }

    public int getAdminPort() {
        TarsNativeServer current = this.server;
        return current != null ? current.getAdminPort() : -1;
    }

    public List<String> getRegisteredServants() {
        return registeredServants;
    }

    private List<TarsServantCatalog.ServantEntry> discoverServants() {
        TarsServantCatalog catalog = aotCatalogProvider.getIfAvailable();
        if (catalog != null) {
            return catalog.servants();
        }
        Map<String, Object> beans = applicationContext.getBeansWithAnnotation(TarsServant.class);
        if (beans.isEmpty()) {
            return List.of();
        }
        List<TarsServantCatalog.ServantEntry> entries = new ArrayList<>(beans.size());
        for (Map.Entry<String, Object> entry : beans.entrySet()) {
            Class<?> targetClass = AopUtils.getTargetClass(entry.getValue());
            TarsServant ann = AnnotatedElementUtils.findMergedAnnotation(targetClass, TarsServant.class);
            if (ann == null) {
                ann = applicationContext.findAnnotationOnBean(entry.getKey(), TarsServant.class);
            }
            if (ann != null) {
                String name = StringUtils.hasText(ann.value()) ? ann.value() : ann.name();
                entries.add(new TarsServantCatalog.ServantEntry(
                        entry.getKey(),
                        name != null ? name : "",
                        ann.host() != null ? ann.host() : "",
                        ann.port()));
            }
        }
        return entries;
    }

    private void registerFilters(TarsNativeServer.Builder builder) {
        Set<Filter> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Map<String, TarsFilterRegistration> registrations =
                applicationContext.getBeansOfType(TarsFilterRegistration.class);
        for (TarsFilterRegistration reg : registrations.values()) {
            builder.filter(reg.kind(), reg.filter());
            seen.add(reg.filter());
        }
        Map<String, Filter> plainFilters = applicationContext.getBeansOfType(Filter.class);
        for (Filter filter : plainFilters.values()) {
            if (seen.add(filter)) {
                builder.filter(FilterKind.SERVER, filter);
            }
        }
    }

    private void notifyListeners(TarsNativeServer nativeServer, List<String> boundNames) {
        Map<String, AppContextListener> listeners = applicationContext.getBeansOfType(AppContextListener.class);
        if (listeners.isEmpty()) {
            return;
        }
        AppContext appContext = nativeServer.getAppContext();
        for (AppContextListener listener : listeners.values()) {
            for (String fullObjName : boundNames) {
                ServantHomeSkeleton skeleton = appContext.getCapHomeSkeleton(fullObjName);
                if (skeleton != null) {
                    listener.appServantStarted(new DefaultAppServantEvent(skeleton));
                }
            }
            listener.appContextStarted(new DefaultAppContextEvent(appContext));
        }
    }

    private void startKeepAliveThread() {
        CountDownLatch latch = new CountDownLatch(1);
        this.keepAliveLatch = latch;
        Thread thread = new Thread(() -> {
            try {
                latch.await();
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, "tars-spring-keepalive");
        thread.setDaemon(false);
        this.keepAliveThread = thread;
        thread.start();
    }

    private void stopKeepAliveThread() {
        CountDownLatch latch = this.keepAliveLatch;
        this.keepAliveLatch = null;
        if (latch != null) {
            latch.countDown();
        }
        Thread thread = this.keepAliveThread;
        this.keepAliveThread = null;
        if (thread != null && thread.isAlive()) {
            thread.interrupt();
        }
    }

    public static String resolveConfigFile(TarsProperties properties, Environment environment) {
        if (properties != null && StringUtils.hasText(properties.configFile())) {
            return properties.configFile();
        }
        if (environment != null) {
            String fromEnv = environment.getProperty("config");
            if (StringUtils.hasText(fromEnv)) {
                return fromEnv.trim();
            }
        }
        String sysProp = System.getProperty("config");
        return StringUtils.hasText(sysProp) ? sysProp.trim() : null;
    }

    public static ServerConfig loadServerConfig(String configFile, Communicator communicator) {
        try {
            ServerConfig loaded = new ServerConfig().load(Config.parseFile(configFile));
            if (loaded.getCommunicatorConfig() == null) {
                CommunicatorConfig commCfg = communicator != null && communicator.getCommunicatorConfig() != null
                        ? communicator.getCommunicatorConfig()
                        : new CommunicatorConfig();
                loaded.setCommunicatorConfig(commCfg);
            }
            return loaded;
        } catch (IOException e) {
            throw new IllegalStateException("[TARS] Failed to load server.conf from: " + configFile, e);
        }
    }

    public static String qualifyObjName(String rawName, String app, String server) {
        String trimmed = rawName.trim();
        long dotCount = trimmed.chars().filter(ch -> ch == '.').count();
        if (dotCount >= 2) {
            return trimmed;
        }
        return app + "." + server + "." + trimmed;
    }
}
