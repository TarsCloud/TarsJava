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
package com.qq.tars.spring.config;

import com.qq.tars.client.CommunicatorConfig;
import com.qq.tars.common.util.Constants;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * Immutable Java record-based configuration properties for Tars Spring Boot 4 applications.
 *
 * <p>Allows running Tars RPC services purely from {@code application.yml} / CLI flags
 * (e.g. {@code --tars.port=18080} or {@code TARS_PORT=18080}) without requiring a legacy
 * {@code server.conf}, while still supporting {@code --config=/path/to/server.conf} or
 * {@code tars.config-file} when deployed under TarsAdmin.
 */
@ConfigurationProperties(prefix = "tars")
public record TarsProperties(
        Boolean enabled,
        String app,
        String server,
        String host,
        Integer port,
        String adminHost,
        Integer adminPort,
        Boolean adminEnabled,
        Integer threads,
        Integer timeoutMs,
        String configFile,
        Boolean keepAlive,
        Boolean startWithoutServants,
        ClientProperties client
) {

    public TarsProperties {
        enabled = enabled != null ? enabled : Boolean.TRUE;
        app = StringUtils.hasText(app) ? app.trim() : "TarsApp";
        server = StringUtils.hasText(server) ? server.trim() : "TarsServer";
        host = StringUtils.hasText(host) ? host.trim() : "0.0.0.0";
        port = port != null ? port : 18080;
        adminHost = StringUtils.hasText(adminHost) ? adminHost.trim() : "127.0.0.1";
        adminPort = adminPort != null ? adminPort : -1;
        adminEnabled = adminEnabled != null ? adminEnabled : Boolean.FALSE;
        threads = (threads != null && threads > 0) ? threads : Math.max(2, Runtime.getRuntime().availableProcessors());
        timeoutMs = (timeoutMs != null && timeoutMs > 0) ? timeoutMs : 60000;
        configFile = configFile != null ? configFile.trim() : "";
        keepAlive = keepAlive != null ? keepAlive : Boolean.TRUE;
        startWithoutServants = startWithoutServants != null ? startWithoutServants : Boolean.FALSE;
        client = client != null ? client : ClientProperties.defaults();
    }

    public static TarsProperties defaults() {
        return new TarsProperties(
                null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    /**
     * Build a {@link CommunicatorConfig} initialized from {@link #client()} and {@link #app()}/{@link #server()}.
     */
    public CommunicatorConfig toCommunicatorConfig() {
        CommunicatorConfig cfg = client.toCommunicatorConfig();
        if (!StringUtils.hasText(client.moduleName())
                || Constants.DEFAULT_MODULE_NAME.equals(client.moduleName())) {
            cfg.setModuleName(app + "." + server);
        }
        return cfg;
    }

    /**
     * Client-side communicator properties under {@code tars.client.*}.
     */
    public record ClientProperties(
            String locator,
            Integer syncInvokeTimeout,
            Integer asyncInvokeTimeout,
            Integer refreshEndpointInterval,
            Integer reportInterval,
            Integer connections,
            Integer connectTimeout,
            String moduleName,
            Boolean enableSet,
            String setDivision,
            String charsetName,
            Integer corePoolSize,
            Integer maxPoolSize,
            Integer keepAliveTime,
            Integer queueSize
    ) {

        public ClientProperties {
            locator = locator != null ? locator.trim() : "";
            syncInvokeTimeout = (syncInvokeTimeout != null && syncInvokeTimeout > 0)
                    ? syncInvokeTimeout : Constants.DEFAULT_SYNC_TIME;
            asyncInvokeTimeout = (asyncInvokeTimeout != null && asyncInvokeTimeout > 0)
                    ? asyncInvokeTimeout : Constants.DEFAULT_ASYNC_TIME;
            refreshEndpointInterval = (refreshEndpointInterval != null && refreshEndpointInterval > 0)
                    ? refreshEndpointInterval : Constants.default_refresh_interval;
            reportInterval = (reportInterval != null && reportInterval > 0)
                    ? reportInterval : Constants.default_report_interval;
            connections = (connections != null && connections > 0)
                    ? connections : Constants.DEFAULT_CONNECTION;
            connectTimeout = (connectTimeout != null && connectTimeout > 0)
                    ? connectTimeout : Constants.DEFAULT_CONNECTION_TIMEOUT;
            moduleName = StringUtils.hasText(moduleName) ? moduleName.trim() : Constants.DEFAULT_MODULE_NAME;
            enableSet = enableSet != null ? enableSet : Boolean.FALSE;
            setDivision = setDivision != null ? setDivision.trim() : "";
            charsetName = StringUtils.hasText(charsetName) ? charsetName.trim() : Constants.DEFAULT_CHARSET_STRING;
            corePoolSize = (corePoolSize != null && corePoolSize > 0) ? corePoolSize : Constants.DEFAULT_CORE_POOL_SIZE;
            maxPoolSize = (maxPoolSize != null && maxPoolSize > 0) ? maxPoolSize : Constants.DEFAULT_MAX_POOL_SIZE;
            keepAliveTime = (keepAliveTime != null && keepAliveTime > 0) ? keepAliveTime : Constants.DEFAULT_KEEPALIVE_TIME;
            queueSize = (queueSize != null && queueSize > 0) ? queueSize : Constants.DEFAULT_QUEUE_SIZE;
        }

        public static ClientProperties defaults() {
            return new ClientProperties(
                    null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        }

        public CommunicatorConfig toCommunicatorConfig() {
            CommunicatorConfig cfg = new CommunicatorConfig();
            if (StringUtils.hasText(locator)) {
                cfg.setLocator(locator);
            }
            cfg.setSyncInvokeTimeout(syncInvokeTimeout);
            cfg.setAsyncInvokeTimeout(asyncInvokeTimeout);
            cfg.setRefreshEndpointInterval(refreshEndpointInterval);
            cfg.setReportInterval(reportInterval);
            cfg.setConnections(connections);
            cfg.setConnectTimeout(connectTimeout);
            cfg.setModuleName(moduleName);
            cfg.setEnableSet(enableSet);
            if (StringUtils.hasText(setDivision)) {
                cfg.setSetDivision(setDivision);
            }
            cfg.setCharsetName(charsetName);
            cfg.setCorePoolSize(corePoolSize);
            cfg.setMaxPoolSize(maxPoolSize);
            cfg.setKeepAliveTime(keepAliveTime);
            cfg.setQueueSize(queueSize);
            return cfg;
        }
    }
}
