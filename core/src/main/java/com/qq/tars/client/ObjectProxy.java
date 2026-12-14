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

import com.qq.tars.client.push.PushCallback;
import com.qq.tars.client.rpc.tars.TarsInvoker;
import com.qq.tars.client.support.ServantCacheManager;
import com.qq.tars.client.util.ParseTools;
import com.qq.tars.common.support.ScheduledExecutorManager;
import com.qq.tars.common.util.Constants;
import com.qq.tars.common.util.StringUtils;
import com.qq.tars.protocol.tars.TarsInputStream;
import com.qq.tars.register.RegisterManager;
import com.qq.tars.rpc.common.InvokeContext;
import com.qq.tars.rpc.common.Invoker;
import com.qq.tars.rpc.common.LoadBalance;
import com.qq.tars.rpc.common.ProtocolInvoker;
import com.qq.tars.rpc.common.Url;
import com.qq.tars.rpc.common.exc.NoInvokerException;
import com.qq.tars.rpc.exc.ClientException;
import com.qq.tars.rpc.exc.NoConnectionException;
import com.qq.tars.rpc.exc.TarsException;
import com.qq.tars.rpc.protocol.tars.TarsBodyReader;
import com.qq.tars.rpc.protocol.tars.TarsBodyWriter;
import com.qq.tars.rpc.protocol.tars.TarsProxyInvoker;
import com.qq.tars.rpc.protocol.tars.support.TarsAbstractCallback;
import com.qq.tars.support.log.LoggerFactory;
import com.qq.tars.support.stat.InvokeStatHelper;

import java.util.Collections;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class ObjectProxy<T> implements TarsProxyInvoker {
    private static final Logger logger = LoggerFactory.getClientLogger();
    private static final Class<?>[] EMPTY_PARAM_TYPES = new Class<?>[0];
    private static final Object[] EMPTY_ARGS = new Object[0];
    private static final InvokeContext EMPTY_INVOKE_CONTEXT = new StaticInvokeContext("", Collections.emptyMap());

    private final Class<T> api;
    private final Communicator communicator;
    private final ServantCacheManager servantCacheManager = ServantCacheManager.getInstance();

    private volatile ServantProxyConfig servantProxyConfig;

    private final LoadBalance<T> loadBalancer;
    private final ProtocolInvoker<T> protocolInvoker;
    private volatile PushCallback pushCallback;
    private ScheduledFuture<?> statReportFuture;
    private ScheduledFuture<?> queryRefreshFuture;

    private final Object refreshLock = new Object();
    private final Random random = new Random(System.currentTimeMillis() / 1000);

    public ObjectProxy(Class<T> api, ServantProxyConfig servantProxyConfig, LoadBalance<T> loadBalance,
                       ProtocolInvoker<T> protocolInvoker, Communicator communicator) {
        this.api = api;
        this.communicator = communicator;
        this.servantProxyConfig = servantProxyConfig;
        this.loadBalancer = loadBalance;
        this.protocolInvoker = protocolInvoker;
        this.initialize();
    }

    private InvokeContext createSelectContext(String functionName, Map<String, String> context) {
        if (context == null || context.isEmpty()) {
            return EMPTY_INVOKE_CONTEXT;
        }
        return new StaticInvokeContext(functionName, context);
    }

    private Invoker<T> selectInvoker(String functionName, Map<String, String> context) throws NoInvokerException {
        return loadBalancer.select(createSelectContext(functionName, context));
    }

    private RuntimeException translateException(Throwable e) {
        if (logger.isLoggable(Level.FINE)) {
            logger.log(Level.FINE, servantProxyConfig.getSimpleObjectName() + " error occurred on invoke|"
                    + e.getLocalizedMessage(), e);
        }
        if (e instanceof NoInvokerException) {
            return new NoConnectionException(servantProxyConfig.getSimpleObjectName(), e.getLocalizedMessage(), e);
        }
        if (e instanceof TarsException) {
            return (TarsException) e;
        }
        if (e instanceof Error) {
            throw (Error) e;
        }
        return new ClientException(servantProxyConfig.getSimpleObjectName(), e.getLocalizedMessage(), e);
    }

    @Override
    public <R> R invokeSync(String functionName, TarsBodyWriter writer, TarsBodyReader<R> reader,
                            Map<String, String> context) {
        try {
            Invoker<T> invoker = selectInvoker(functionName, context);
            if (invoker instanceof TarsInvoker) {
                return ((TarsInvoker<T>) invoker).invokeSync(functionName, writer, reader, context);
            }
            throw new IllegalStateException("Unsupported invoker type: " + invoker.getClass().getName());
        } catch (Throwable e) {
            throw translateException(e);
        }
    }

    @Override
    public void invokeAsync(String functionName, TarsBodyWriter writer, TarsAbstractCallback callback,
                            Consumer<TarsInputStream> onSuccess, Map<String, String> context) {
        try {
            Invoker<T> invoker = selectInvoker(functionName, context);
            if (invoker instanceof TarsInvoker) {
                ((TarsInvoker<T>) invoker).invokeAsync(functionName, writer, callback, onSuccess, context);
                return;
            }
            throw new IllegalStateException("Unsupported invoker type: " + invoker.getClass().getName());
        } catch (Throwable e) {
            throw translateException(e);
        }
    }

    @Override
    public <R> CompletableFuture<R> invokePromise(String functionName, TarsBodyWriter writer,
                                                  TarsBodyReader<R> reader, Map<String, String> context) {
        try {
            Invoker<T> invoker = selectInvoker(functionName, context);
            if (invoker instanceof TarsInvoker) {
                return ((TarsInvoker<T>) invoker).invokePromise(functionName, writer, reader, context);
            }
            throw new IllegalStateException("Unsupported invoker type: " + invoker.getClass().getName());
        } catch (Throwable e) {
            throw translateException(e);
        }
    }

    @Override
    public void tars_ping() {
        try {
            Invoker<T> invoker = selectInvoker(Constants.TARS_PING, null);
            if (invoker instanceof TarsInvoker) {
                ((TarsInvoker<T>) invoker).invokePing(null);
                return;
            }
            throw new IllegalStateException("Unsupported invoker type: " + invoker.getClass().getName());
        } catch (Throwable e) {
            throw translateException(e);
        }
    }

    public Url selectUrl() {
        return loadBalancer.select(EMPTY_INVOKE_CONTEXT).getUrl();
    }

    @Override
    public Class<T> getApi() {
        return api;
    }

    @Override
    public String getObjectName() {
        return servantProxyConfig.getSimpleObjectName();
    }

    @Override
    public void refresh() {
        synchronized (refreshLock) {
            registryStatReporter();
            registryServantNodeRefresher();
            protocolInvoker.refresh();
            loadBalancer.refresh(protocolInvoker.getInvokers());
        }
    }

    @Override
    public void destroy() {
        if (statReportFuture != null) {
            statReportFuture.cancel(false);
        }
        if (queryRefreshFuture != null) {
            queryRefreshFuture.cancel(false);
        }
        protocolInvoker.destroy();
    }

    @Override
    public ServantProxyConfig getConfig() {
        return servantProxyConfig;
    }

    @Override
    public void setPushCallback(PushCallback callback) {
        this.pushCallback = callback;
        this.protocolInvoker.setPushCallback(callback);
    }

    @Override
    public void setPushCallback(PushCallback callback, long keepAliveIntervalMs) {
        this.pushCallback = callback;
        this.protocolInvoker.setPushCallback(callback, keepAliveIntervalMs);
    }

    @Override
    public PushCallback getPushCallback() {
        return this.pushCallback;
    }

    @Override
    public void updateEndpoints(String objectNameWithEndpoints) {
        if (StringUtils.isEmpty(objectNameWithEndpoints)) {
            throw new IllegalArgumentException("objectNameWithEndpoints must not be empty");
        }
        synchronized (refreshLock) {
            servantProxyConfig.setObjectName(objectNameWithEndpoints);
            refresh();
        }
    }

    private void initialize() {
        loadBalancer.refresh(protocolInvoker.getInvokers());

        if (StringUtils.isNotEmpty(this.servantProxyConfig.getLocator())
                && !StringUtils.isEmpty(this.servantProxyConfig.getStat())) {
            this.registryStatReporter();
        }
        if (!servantProxyConfig.isDirectConnection()) {
            this.registryServantNodeRefresher();
        }
    }

    private void registryStatReporter() {
        if (this.statReportFuture != null && !this.statReportFuture.isCancelled()) {
            this.statReportFuture.cancel(false);
        }
        if (!StringUtils.isEmpty(communicator.getCommunicatorConfig().getStat())) {
            int interval = servantProxyConfig.getReportInterval();
            int initialDelay = interval + (random.nextInt(30) * 1000);
            this.statReportFuture = ScheduledExecutorManager.getInstance()
                    .scheduleAtFixedRate(new ServantStatReporter(), initialDelay, interval, TimeUnit.MILLISECONDS);
        }
    }

    private void registryServantNodeRefresher() {
        if (this.queryRefreshFuture != null && !this.queryRefreshFuture.isCancelled()) {
            this.queryRefreshFuture.cancel(false);
        }
        if (!servantProxyConfig.isDirectConnection()) {
            int interval = servantProxyConfig.getRefreshInterval();
            int initialDelay = interval + (random.nextInt(30) * 1000);
            this.queryRefreshFuture = ScheduledExecutorManager.getInstance()
                    .scheduleAtFixedRate(new ServantNodeRefresher(), initialDelay, interval, TimeUnit.MILLISECONDS);
        }
    }

    private static final class StaticInvokeContext implements InvokeContext {
        private final String methodName;
        private final Map<String, String> attachments;
        private Invoker<?> invoker;

        StaticInvokeContext(String methodName, Map<String, String> attachments) {
            this.methodName = methodName;
            this.attachments = attachments != null ? attachments : Collections.emptyMap();
        }

        @Override
        public void setInvoker(Invoker<?> invoker) {
            this.invoker = invoker;
        }

        @Override
        public Invoker<?> getInvoker() {
            return invoker;
        }

        @Override
        public String getMethodName() {
            return methodName;
        }

        @Override
        public Object[] getArguments() {
            return EMPTY_ARGS;
        }

        @Override
        public Class<?>[] getParameterTypes() {
            return EMPTY_PARAM_TYPES;
        }

        @Override
        public Object getAttachment(String key) {
            return attachments.get(key);
        }

        @Override
        public Object getAttachment(String key, String defaultValue) {
            String value = attachments.get(key);
            return value != null ? value : defaultValue;
        }

        @Override
        public Map<String, String> getAttachments() {
            return attachments;
        }
    }

    private class ServantNodeRefresher implements Runnable {
        @Override
        public void run() {
            long begin = System.currentTimeMillis();
            try {
                String nodes;
                if (RegisterManager.getInstance().getHandler() != null) {
                    nodes = ParseTools.parse(
                            RegisterManager.getInstance().getHandler().query(servantProxyConfig.getSimpleObjectName()),
                            servantProxyConfig.getSimpleObjectName());
                } else {
                    nodes = communicator.getQueryHelper().getServerNodes(servantProxyConfig);
                }
                if (nodes != null && !nodes.equals(servantProxyConfig.getObjectName())) {
                    servantCacheManager.save(communicator.getId(), servantProxyConfig.getSimpleObjectName(), nodes,
                            communicator.getCommunicatorConfig().getDataPath());
                    servantProxyConfig.setObjectName(nodes);
                    refresh();
                }
                logger.log(Level.FINE, "{0} sync server|{1}", new Object[]{servantProxyConfig.getSimpleObjectName(), nodes});
            } catch (Throwable e) {
                logger.log(Level.SEVERE, servantProxyConfig.getSimpleObjectName() + " error sync server", e);
            } finally {
                logger.log(Level.INFO, "ServantNodeRefresher run({0}), use: {1}",
                        new Object[]{servantProxyConfig.getSimpleObjectName(), (System.currentTimeMillis() - begin)});
            }
        }
    }

    private class ServantStatReporter implements Runnable {
        @Override
        public void run() {
            long begin = System.currentTimeMillis();
            try {
                communicator.getStatHelper().report(
                        InvokeStatHelper.getInstance().getProxyStat(servantProxyConfig.getSimpleObjectName()), true);
            } catch (Exception e) {
                logger.log(Level.SEVERE, "report stat worker error|" + servantProxyConfig.getSimpleObjectName(), e);
            } finally {
                logger.info("ServantStatReproter run(), use: " + (System.currentTimeMillis() - begin));
            }
        }
    }
}
