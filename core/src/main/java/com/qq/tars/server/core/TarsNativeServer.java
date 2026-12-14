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

import com.qq.tars.client.Communicator;
import com.qq.tars.client.CommunicatorConfig;
import com.qq.tars.client.CommunicatorFactory;
import com.qq.tars.common.Filter;
import com.qq.tars.common.FilterKind;
import com.qq.tars.common.support.Endpoint;
import com.qq.tars.common.util.Config;
import com.qq.tars.common.util.Constants;
import com.qq.tars.common.util.StringUtils;
import com.qq.tars.context.TarsContext;
import com.qq.tars.protocol.tars.TarsInputStream;
import com.qq.tars.rpc.netty.NettyTransporterFactory;
import com.qq.tars.rpc.netty.NettyTransporterServer;
import com.qq.tars.rpc.protocol.tars.TarsBodyWriter;
import com.qq.tars.rpc.protocol.tars.TarsDispatchableServant;
import com.qq.tars.rpc.protocol.tars.TarsDispatcherRegistry;
import com.qq.tars.rpc.protocol.tars.TarsServantDispatcher;
import com.qq.tars.rpc.protocol.tars.TarsServantRequest;
import com.qq.tars.rpc.protocol.tars.TarsServantResponse;
import com.qq.tars.server.apps.BaseAppContext;
import com.qq.tars.server.config.ConfigurationManager;
import com.qq.tars.server.config.ServantAdapterConfig;
import com.qq.tars.server.config.ServerConfig;
import com.qq.tars.support.admin.impl.AdminFServantImpl;
import com.qq.tars.support.om.OmConstants;
import com.qq.tars.support.push.PushContext;
import com.qq.tars.support.push.PushServer;
import com.qq.tars.support.push.PushServerHandler;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Lightweight, zero-reflection, GraalVM Native Image-ready Tars RPC server runtime.
 *
 * <p>Wires {@link TarsServantProcessor}, {@link ServantHomeSkeleton}, {@link ServerConfig},
 * {@link AppContextManager}, {@link AdminFServantImpl} (when an admin endpoint is configured),
 * {@link NettyTransporterServer}, optional {@link PushServer} / push servants, and graceful shutdown.
 *
 * <pre>{@code
 * TarsNativeServer server = TarsNativeServer.builder()
 *     .app("TestApp").server("HelloServer")
 *     .bind("0.0.0.0", 18080)
 *     .config(args)
 *     .servant("TestApp.HelloServer.HelloObj", new HelloServantImpl())
 *     .build();
 * server.startAndAwait();
 * }</pre>
 */
public final class TarsNativeServer implements AutoCloseable {
    private static final Logger logger = Logger.getLogger(TarsNativeServer.class.getName());

    private final ServerConfig serverConfig;
    private final String defaultHost;
    private final int defaultPort;
    private final int defaultTimeoutMs;
    private final String adminHost;
    private final Integer adminPort;
    private final boolean adminEnabled;
    private final boolean registerShutdownHook;
    private final Map<String, ServantBinding> servantBindings;
    private final Map<String, PushBinding> pushBindings;
    private final Map<FilterKind, List<Filter>> filters;

    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean stopped = new AtomicBoolean(false);
    private final CountDownLatch stopLatch = new CountDownLatch(1);
    private final List<NettyTransporterServer> transporterServers = new ArrayList<>();
    private final Map<String, NettyTransporterServer> servantServerMap = new ConcurrentHashMap<>();
    private final Map<String, PushServer> dedicatedPushServers = new ConcurrentHashMap<>();

    private volatile NativeAppContext appContext;
    private volatile NettyTransporterServer primaryServer;
    private volatile NettyTransporterServer adminServer;
    private volatile Thread shutdownHookThread;

    private TarsNativeServer(Builder builder) {
        this.serverConfig = builder.resolveServerConfig();
        this.defaultHost = builder.host;
        this.defaultPort = builder.port;
        this.defaultTimeoutMs = builder.timeoutMs;
        this.adminHost = builder.adminHost;
        this.adminPort = builder.adminPort;
        this.adminEnabled = builder.adminEnabled;
        this.registerShutdownHook = builder.registerShutdownHook;
        this.servantBindings = Collections.unmodifiableMap(new LinkedHashMap<>(builder.servants));
        this.pushBindings = Collections.unmodifiableMap(new LinkedHashMap<>(builder.pushServants));
        Map<FilterKind, List<Filter>> filterCopy = new EnumMap<>(FilterKind.class);
        for (Map.Entry<FilterKind, List<Filter>> entry : builder.filters.entrySet()) {
            filterCopy.put(entry.getKey(), Collections.unmodifiableList(new ArrayList<>(entry.getValue())));
        }
        this.filters = Collections.unmodifiableMap(filterCopy);
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Start all configured Tars RPC transports, register servants/dispatchers, and install shutdown hook.
     *
     * @return {@code this} for fluent chaining
     */
    public synchronized TarsNativeServer start() {
        if (!started.compareAndSet(false, true)) {
            return this;
        }
        if (stopped.get()) {
            throw new IllegalStateException("TarsNativeServer has already been stopped");
        }

        ConfigurationManager.getInstance().setServerConfig(serverConfig);
        CommunicatorConfig commCfg = serverConfig.getCommunicatorConfig();
        if (commCfg == null) {
            commCfg = new CommunicatorConfig();
            serverConfig.setCommunicatorConfig(commCfg);
        }
        ConfigurationManager.getInstance().setCommunicatorConfig(commCfg);
        if (CommunicatorFactory.getInstance().getCommunicator() == null) {
            Communicator comm = CommunicatorFactory.getInstance().getCommunicator(commCfg);
            CommunicatorFactory.getInstance().setCommunicator(comm);
        }

        NativeAppContext ctx = new NativeAppContext();
        for (Map.Entry<FilterKind, List<Filter>> entry : filters.entrySet()) {
            for (Filter filter : entry.getValue()) {
                filter.init();
                ctx.addFilter(entry.getKey(), filter);
            }
        }

        // Group RPC servants by bind key so multiple servants on the same host:port share one NettyTransporterServer
        Map<String, AdapterGroup> bindGroups = new LinkedHashMap<>();

        for (Map.Entry<String, ServantBinding> entry : servantBindings.entrySet()) {
            String objName = entry.getKey();
            ServantBinding binding = entry.getValue();
            ServantAdapterConfig adapterConfig = resolveServantAdapterConfig(objName, binding.host, binding.port);
            serverConfig.getServantAdapterConfMap().put(objName, adapterConfig);

            ServantHomeSkeleton skeleton = new ServantHomeSkeleton(objName, binding.dispatcher);
            skeleton.setAppContext(ctx);
            ctx.skeletonMap.put(objName, skeleton);
            TarsDispatcherRegistry.getInstance().register(objName, binding.dispatcher);

            String groupKey = endpointGroupKey(binding.host != null ? binding.host : adapterConfig.getEndpoint().host(),
                    binding.port != null ? binding.port : adapterConfig.getEndpoint().port(),
                    binding.host == null && binding.port == null && !hasConfiguredAdapter(objName));
            AdapterGroup group = bindGroups.computeIfAbsent(groupKey, k -> new AdapterGroup(adapterConfig, true));
            group.servantNames.add(objName);
        }

        for (Map.Entry<String, PushBinding> entry : pushBindings.entrySet()) {
            String objName = entry.getKey();
            PushBinding binding = entry.getValue();
            if (binding.host != null && binding.port != null) {
                PushServer pushServer = new PushServer(binding.host, binding.port, binding.handler);
                pushServer.start();
                dedicatedPushServers.put(objName, pushServer);
            } else {
                ServantAdapterConfig adapterConfig = resolveServantAdapterConfig(objName, null, null);
                serverConfig.getServantAdapterConfMap().put(objName, adapterConfig);
                TarsServantDispatcher<PushServerHandler> dispatcher = new PushServantDispatcher(binding.handler);
                ServantHomeSkeleton skeleton = new ServantHomeSkeleton(objName, dispatcher);
                skeleton.setAppContext(ctx);
                ctx.skeletonMap.put(objName, skeleton);
                TarsDispatcherRegistry.getInstance().register(objName, dispatcher);

                String groupKey = endpointGroupKey(adapterConfig.getEndpoint().host(),
                        adapterConfig.getEndpoint().port(), !hasConfiguredAdapter(objName));
                AdapterGroup group = bindGroups.computeIfAbsent(groupKey, k -> new AdapterGroup(adapterConfig, true));
                group.servantNames.add(objName);
            }
        }

        // Configure AdminFServantImpl when an explicit admin bind or server.conf <local> endpoint is configured
        Endpoint adminEndpoint = resolveAdminEndpoint();
        if (adminEndpoint != null) {
            ServantAdapterConfig adminAdapter = ServantAdapterConfig.makeServantAdapterConfig(
                    adminEndpoint,
                    String.format("%s.%s.%s", serverConfig.getApplication(), serverConfig.getServerName(), OmConstants.AdminServant),
                    serverConfig);
            serverConfig.getServantAdapterConfMap().put(OmConstants.AdminServant, adminAdapter);
            serverConfig.setLocal(adminEndpoint);

            ServantHomeSkeleton adminSkeleton = new ServantHomeSkeleton(OmConstants.AdminServant, new AdminFServantImpl());
            adminSkeleton.setAppContext(ctx);
            ctx.skeletonMap.put(OmConstants.AdminServant, adminSkeleton);
            TarsDispatcherRegistry.getInstance().register(OmConstants.AdminServant, adminSkeleton.getDispatcher());

            String adminKey = endpointGroupKey(adminEndpoint.host(), adminEndpoint.port(), false);
            AdapterGroup group = bindGroups.get(adminKey);
            if (group != null && adminEndpoint.port() > 0) {
                group.servantNames.add(OmConstants.AdminServant);
                group.includesAdmin = true;
            } else {
                AdapterGroup adminGroup = new AdapterGroup(adminAdapter, false);
                adminGroup.servantNames.add(OmConstants.AdminServant);
                adminGroup.includesAdmin = true;
                bindGroups.put("admin:" + adminKey, adminGroup);
            }
        }

        // If no servants were registered yet but a default bind was configured, still allow binding cleanly
        if (bindGroups.isEmpty() && dedicatedPushServers.isEmpty()) {
            Endpoint ep = new Endpoint("tcp", defaultHost, defaultPort, defaultTimeoutMs, 0, 0, null);
            String defaultObj = serverConfig.getApplication() + "." + serverConfig.getServerName() + ".DefaultObj";
            ServantAdapterConfig defaultAdapter = ServantAdapterConfig.makeServantAdapterConfig(ep, defaultObj, serverConfig);
            bindGroups.put("default", new AdapterGroup(defaultAdapter, true));
        }

        this.appContext = ctx;
        AppContextManager.getInstance().setAppContext(ctx);

        NettyTransporterFactory factory = new NettyTransporterFactory();
        try {
            for (AdapterGroup group : bindGroups.values()) {
                TarsServantProcessor processor = new TarsServantProcessor();
                NettyTransporterServer server = (NettyTransporterServer) factory.getTransporterServer(
                        group.adapterConfig, processor);
                server.bind();
                transporterServers.add(server);
                if (group.primaryCandidate && primaryServer == null) {
                    primaryServer = server;
                }
                if (group.includesAdmin) {
                    adminServer = server;
                }
                for (String servantName : group.servantNames) {
                    servantServerMap.put(servantName, server);
                }
                logger.log(Level.INFO, "[tars-native] listening on {0} for servants={1}",
                        new Object[]{server.getLocalAddress(), group.servantNames});
            }
        } catch (Throwable t) {
            stop();
            throw t;
        }

        if (registerShutdownHook) {
            Thread hook = new Thread(this::stopFromHook, "tars-native-shutdown-hook");
            this.shutdownHookThread = hook;
            try {
                Runtime.getRuntime().addShutdownHook(hook);
            } catch (IllegalStateException ignored) {
                // JVM already shutting down
            }
        }
        return this;
    }

    /**
     * Start the server and block the calling thread until {@link #stop()} is invoked or the JVM shuts down.
     */
    public void startAndAwait() throws InterruptedException {
        start();
        stopLatch.await();
    }

    private void stopFromHook() {
        this.shutdownHookThread = null;
        stop();
    }

    /**
     * Gracefully stop all listening transports and release resources.
     */
    public synchronized void stop() {
        if (!stopped.compareAndSet(false, true)) {
            return;
        }
        Thread hook = this.shutdownHookThread;
        this.shutdownHookThread = null;
        if (hook != null) {
            try {
                Runtime.getRuntime().removeShutdownHook(hook);
            } catch (IllegalStateException ignored) {
                // Shutdown already in progress
            }
        }
        for (NettyTransporterServer server : transporterServers) {
            try {
                server.stop();
            } catch (Throwable t) {
                logger.log(Level.WARNING, "[tars-native] error stopping transport server", t);
            }
        }
        transporterServers.clear();
        servantServerMap.clear();

        for (PushServer pushServer : dedicatedPushServers.values()) {
            try {
                pushServer.shutdown();
            } catch (Throwable t) {
                logger.log(Level.WARNING, "[tars-native] error stopping push server", t);
            }
        }
        dedicatedPushServers.clear();
        stopLatch.countDown();
    }

    @Override
    public void close() {
        stop();
    }

    public boolean isRunning() {
        return started.get() && !stopped.get();
    }

    /**
     * Return the actual bound TCP port of the primary server adapter (supports ephemeral port {@code 0}).
     */
    public int getBoundPort() {
        NettyTransporterServer primary = this.primaryServer;
        if (primary == null && !transporterServers.isEmpty()) {
            primary = transporterServers.get(0);
        }
        if (primary != null) {
            InetSocketAddress addr = primary.getLocalAddress();
            return addr != null ? addr.getPort() : -1;
        }
        if (!dedicatedPushServers.isEmpty()) {
            return dedicatedPushServers.values().iterator().next().getPort();
        }
        return -1;
    }

    /**
     * Return the actual bound TCP port for a specific registered servant or push servant.
     */
    public int getBoundPort(String objName) {
        NettyTransporterServer srv = servantServerMap.get(objName);
        if (srv != null) {
            InetSocketAddress addr = srv.getLocalAddress();
            return addr != null ? addr.getPort() : -1;
        }
        PushServer pushServer = dedicatedPushServers.get(objName);
        if (pushServer != null) {
            return pushServer.getPort();
        }
        return -1;
    }

    /**
     * Return the bound AdminObj port, or {@code -1} if AdminObj is not enabled.
     */
    public int getAdminPort() {
        NettyTransporterServer admin = this.adminServer;
        if (admin == null) {
            return -1;
        }
        InetSocketAddress addr = admin.getLocalAddress();
        return addr != null ? addr.getPort() : -1;
    }

    /**
     * Return the dedicated {@link PushServer} for {@code objName}, if registered with its own bind endpoint.
     */
    public PushServer getPushServer(String objName) {
        return dedicatedPushServers.get(objName);
    }

    public ServerConfig getServerConfig() {
        return serverConfig;
    }

    public AppContext getAppContext() {
        return appContext;
    }

    private boolean hasConfiguredAdapter(String objName) {
        Map<String, ServantAdapterConfig> map = serverConfig.getServantAdapterConfMap();
        if (map == null) {
            return false;
        }
        ServantAdapterConfig cfg = map.get(objName);
        return cfg != null && cfg.getEndpoint() != null;
    }

    private ServantAdapterConfig resolveServantAdapterConfig(String objName, String overrideHost, Integer overridePort) {
        Map<String, ServantAdapterConfig> existingMap = serverConfig.getServantAdapterConfMap();
        ServantAdapterConfig existing = existingMap != null ? existingMap.get(objName) : null;
        if (existing != null && existing.getEndpoint() != null && overrideHost == null && overridePort == null) {
            return existing;
        }
        String h = overrideHost != null ? overrideHost : defaultHost;
        int p = overridePort != null ? overridePort : defaultPort;
        Endpoint endpoint = new Endpoint("tcp", h, p, defaultTimeoutMs, 0, 0, null);
        return ServantAdapterConfig.makeServantAdapterConfig(endpoint, objName, serverConfig);
    }

    private Endpoint resolveAdminEndpoint() {
        if (adminPort != null) {
            String h = (adminHost != null && !adminHost.isEmpty()) ? adminHost : "127.0.0.1";
            return new Endpoint("tcp", h, adminPort, defaultTimeoutMs, 0, 0, null);
        }
        if (serverConfig.getLocal() != null) {
            return serverConfig.getLocal();
        }
        if (adminEnabled) {
            return new Endpoint("tcp", defaultHost, defaultPort, defaultTimeoutMs, 0, 0, null);
        }
        return null;
    }

    private static String endpointGroupKey(String host, int port, boolean useDefaultSharedKey) {
        if (useDefaultSharedKey) {
            return "default:" + host + ":" + port;
        }
        return host + ":" + port;
    }

    private static final class NativeAppContext extends BaseAppContext {
        @Override
        protected void loadServants() {
            // Servants are registered explicitly by TarsNativeServer.Builder
        }
    }

    private static final class AdapterGroup {
        final ServantAdapterConfig adapterConfig;
        final boolean primaryCandidate;
        final List<String> servantNames = new ArrayList<>();
        boolean includesAdmin = false;

        AdapterGroup(ServantAdapterConfig adapterConfig, boolean primaryCandidate) {
            this.adapterConfig = adapterConfig;
            this.primaryCandidate = primaryCandidate;
        }
    }

    private static final class ServantBinding {
        final TarsServantDispatcher<?> dispatcher;
        final String host;
        final Integer port;

        ServantBinding(TarsServantDispatcher<?> dispatcher, String host, Integer port) {
            this.dispatcher = dispatcher;
            this.host = host;
            this.port = port;
        }
    }

    private static final class PushBinding {
        final PushServerHandler handler;
        final String host;
        final Integer port;

        PushBinding(PushServerHandler handler, String host, Integer port) {
            this.handler = handler;
            this.host = host;
            this.port = port;
        }
    }

    /**
     * Bridges a {@link PushServerHandler} onto the standard zero-reflection RPC dispatcher pipeline
     * when sharing the main server port.
     */
    private static final class PushServantDispatcher implements TarsServantDispatcher<PushServerHandler> {
        private static final byte[] EMPTY = new byte[0];
        private final PushServerHandler handler;
        private final AtomicLong nextConnId = new AtomicLong(1);
        private final ConcurrentHashMap<Channel, PushContext> contexts = new ConcurrentHashMap<>();

        PushServantDispatcher(PushServerHandler handler) {
            this.handler = Objects.requireNonNull(handler, "handler");
        }

        @Override
        public Class<PushServerHandler> apiClass() {
            return PushServerHandler.class;
        }

        @Override
        public PushServerHandler servantImpl() {
            return handler;
        }

        @Override
        public TarsBodyWriter dispatch(TarsServantRequest request, TarsInputStream bodyIn,
                                       TarsServantResponse response, Charset charset) {
            Channel channel = TarsContext.current().get(TarsContext.CHANNEL);
            boolean[] firstSeen = new boolean[1];
            PushContext ctx = contexts.computeIfAbsent(channel, ch -> {
                firstSeen[0] = true;
                PushContext created = new PushContext(nextConnId.getAndIncrement(), ch);
                if (ch != null) {
                    ch.closeFuture().addListener(f -> {
                        if (contexts.remove(ch, created)) {
                            handler.onClose(created);
                        }
                    });
                }
                return created;
            });

            byte[] reqBytes;
            ByteBuf bodyBuf = request.getBodyBuffer();
            if (bodyBuf != null && bodyBuf.isReadable()) {
                reqBytes = new byte[bodyBuf.readableBytes()];
                bodyBuf.getBytes(bodyBuf.readerIndex(), reqBytes);
            } else if (request.getData() != null) {
                reqBytes = request.getData();
            } else {
                reqBytes = EMPTY;
            }

            boolean isConnect = firstSeen[0] || Constants.TARS_PUSH_FUNC.equals(request.getFunctionName());
            byte[] reply = isConnect ? handler.onConnect(ctx, reqBytes) : handler.onRequest(ctx, reqBytes);
            response.setData(reply != null ? reply : EMPTY);
            return null;
        }
    }

    public static final class Builder {
        private String app = "TarsApp";
        private String server = "TarsServer";
        private String host = "0.0.0.0";
        private int port = 0;
        private int timeoutMs = 60000;
        private String adminHost;
        private Integer adminPort;
        private boolean adminEnabled = false;
        private boolean registerShutdownHook = true;
        private String configFilePath;
        private ServerConfig explicitServerConfig;
        private final Map<String, ServantBinding> servants = new LinkedHashMap<>();
        private final Map<String, PushBinding> pushServants = new LinkedHashMap<>();
        private final Map<FilterKind, List<Filter>> filters = new EnumMap<>(FilterKind.class);

        private Builder() {
        }

        public Builder app(String app) {
            if (!StringUtils.isEmpty(app)) {
                this.app = app;
            }
            return this;
        }

        public Builder server(String server) {
            if (!StringUtils.isEmpty(server)) {
                this.server = server;
            }
            return this;
        }

        public Builder bind(String host, int port) {
            if (!StringUtils.isEmpty(host)) {
                this.host = host;
            }
            this.port = port;
            return this;
        }

        public Builder bind(int port) {
            this.port = port;
            return this;
        }

        public Builder timeoutMs(int timeoutMs) {
            if (timeoutMs > 0) {
                this.timeoutMs = timeoutMs;
            }
            return this;
        }

        public Builder adminBind(String host, int port) {
            this.adminHost = host;
            this.adminPort = port;
            this.adminEnabled = true;
            return this;
        }

        public Builder enableAdmin(boolean enable) {
            this.adminEnabled = enable;
            return this;
        }

        public Builder shutdownHook(boolean registerShutdownHook) {
            this.registerShutdownHook = registerShutdownHook;
            return this;
        }

        public Builder configFile(String configFilePath) {
            this.configFilePath = configFilePath;
            return this;
        }

        public Builder serverConfig(ServerConfig serverConfig) {
            this.explicitServerConfig = serverConfig;
            return this;
        }

        /**
         * Parse CLI arguments supporting {@code --config=<path>}, {@code --config <path>},
         * {@code --host=<host>}, {@code --port=<port>}, {@code --app=<app>}, {@code --server=<server>},
         * and {@code -Dconfig=<path>}.
         */
        public Builder config(String... args) {
            String sysConfig = System.getProperty("config");
            if (!StringUtils.isEmpty(sysConfig) && StringUtils.isEmpty(this.configFilePath)) {
                this.configFilePath = sysConfig;
            }
            if (args != null) {
                for (int i = 0; i < args.length; i++) {
                    String arg = args[i];
                    if (arg == null) {
                        continue;
                    }
                    if (arg.startsWith("--config=")) {
                        this.configFilePath = arg.substring("--config=".length()).trim();
                    } else if ("--config".equals(arg) && i + 1 < args.length) {
                        this.configFilePath = args[++i].trim();
                    } else if (arg.startsWith("--host=")) {
                        this.host = arg.substring("--host=".length()).trim();
                    } else if (arg.startsWith("--port=")) {
                        this.port = Integer.parseInt(arg.substring("--port=".length()).trim());
                    } else if (arg.startsWith("--app=")) {
                        this.app = arg.substring("--app=".length()).trim();
                    } else if (arg.startsWith("--server=")) {
                        this.server = arg.substring("--server=".length()).trim();
                    }
                }
            }
            return this;
        }

        public Builder servant(String objName, TarsDispatchableServant servant) {
            Objects.requireNonNull(objName, "objName");
            Objects.requireNonNull(servant, "servant");
            return servant(objName, servant._tarsDispatcher(servant));
        }

        public Builder servant(String objName, TarsServantDispatcher<?> dispatcher) {
            Objects.requireNonNull(objName, "objName");
            Objects.requireNonNull(dispatcher, "dispatcher");
            servants.put(objName, new ServantBinding(dispatcher, null, null));
            return this;
        }

        public Builder servant(String objName, String host, int port, TarsDispatchableServant servant) {
            Objects.requireNonNull(objName, "objName");
            Objects.requireNonNull(servant, "servant");
            return servant(objName, host, port, servant._tarsDispatcher(servant));
        }

        public Builder servant(String objName, String host, int port, TarsServantDispatcher<?> dispatcher) {
            Objects.requireNonNull(objName, "objName");
            Objects.requireNonNull(dispatcher, "dispatcher");
            servants.put(objName, new ServantBinding(dispatcher, host, port));
            return this;
        }

        public Builder pushServant(String objName, PushServerHandler handler) {
            Objects.requireNonNull(objName, "objName");
            Objects.requireNonNull(handler, "handler");
            pushServants.put(objName, new PushBinding(handler, null, null));
            return this;
        }

        public Builder pushServant(String objName, String host, int port, PushServerHandler handler) {
            Objects.requireNonNull(objName, "objName");
            Objects.requireNonNull(handler, "handler");
            pushServants.put(objName, new PushBinding(handler, host, port));
            return this;
        }

        public Builder filter(FilterKind kind, Filter filter) {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(filter, "filter");
            filters.computeIfAbsent(kind, k -> new ArrayList<>()).add(filter);
            return this;
        }

        public TarsNativeServer build() {
            return new TarsNativeServer(this);
        }

        private ServerConfig resolveServerConfig() {
            if (explicitServerConfig != null) {
                if (explicitServerConfig.getCommunicatorConfig() == null) {
                    explicitServerConfig.setCommunicatorConfig(new CommunicatorConfig());
                }
                return explicitServerConfig;
            }
            if (!StringUtils.isEmpty(configFilePath)) {
                try {
                    ServerConfig loaded = new ServerConfig().load(Config.parseFile(configFilePath));
                    if (loaded.getCommunicatorConfig() == null) {
                        loaded.setCommunicatorConfig(new CommunicatorConfig());
                    }
                    return loaded;
                } catch (IOException e) {
                    throw new IllegalStateException("Failed to load Tars server config from " + configFilePath, e);
                }
            }
            ServerConfig cfg = new ServerConfig();
            cfg.setApplication(app);
            cfg.setServerName(server);
            cfg.setLocalIP(host);
            cfg.setCommunicatorConfig(new CommunicatorConfig());
            return cfg;
        }
    }
}
