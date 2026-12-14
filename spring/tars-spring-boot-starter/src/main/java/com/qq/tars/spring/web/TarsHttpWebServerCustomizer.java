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
package com.qq.tars.spring.web;

import com.qq.tars.rpc.exc.TarsException;
import com.qq.tars.server.config.ConfigurationManager;
import com.qq.tars.server.config.ServantAdapterConfig;
import com.qq.tars.server.config.ServerConfig;
import com.qq.tars.spring.annotation.TarsHttpService;
import com.qq.tars.spring.server.TarsServantCatalog;
import com.qq.tars.spring.server.TarsSpringServerLifecycle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.boot.web.server.servlet.ConfigurableServletWebServerFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.StringUtils;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Spring Boot 4.2 {@link WebServerFactoryCustomizer} aligning the embedded servlet server's
 * bind host/port with a {@link TarsHttpService} adapter endpoint when running under a Tars
 * {@code server.conf}. Safe no-op when running locally without {@code server.conf}.
 */
public class TarsHttpWebServerCustomizer
        implements WebServerFactoryCustomizer<ConfigurableServletWebServerFactory> {

    private static final Logger log = LoggerFactory.getLogger(TarsHttpWebServerCustomizer.class);

    private final ApplicationContext applicationContext;
    private final ObjectProvider<TarsServantCatalog> aotCatalogProvider;

    public TarsHttpWebServerCustomizer(
            ApplicationContext applicationContext,
            ObjectProvider<TarsServantCatalog> aotCatalogProvider) {
        this.applicationContext = applicationContext;
        this.aotCatalogProvider = aotCatalogProvider;
    }

    @Override
    public void customize(ConfigurableServletWebServerFactory factory) {
        ServerConfig serverCfg = ConfigurationManager.getInstance().getServerConfig();
        if (serverCfg == null || serverCfg.getServantAdapterConfMap() == null
                || serverCfg.getServantAdapterConfMap().isEmpty()) {
            return;
        }
        List<String> httpServiceNames = resolveHttpServiceNames();
        if (httpServiceNames.isEmpty()) {
            return;
        }
        String host = null;
        int port = -1;
        for (String serviceName : httpServiceNames) {
            if (!StringUtils.hasText(serviceName)) {
                continue;
            }
            String fullName = TarsSpringServerLifecycle.qualifyObjName(
                    serviceName, serverCfg.getApplication(), serverCfg.getServerName());
            ServantAdapterConfig adapterConfig = serverCfg.getServantAdapterConfMap().get(fullName);
            if (adapterConfig == null || adapterConfig.getEndpoint() == null) {
                continue;
            }
            if ("tars".equalsIgnoreCase(adapterConfig.getProtocol())) {
                throw new TarsException("[TARS] @TarsHttpService '" + fullName + "' cannot use 'tars' protocol");
            }
            host = adapterConfig.getEndpoint().host();
            port = adapterConfig.getEndpoint().port();
        }
        if (StringUtils.hasText(host) && port >= 0) {
            try {
                factory.setAddress(InetAddress.getByName(host));
                factory.setPort(port);
                log.info("[TARS] Configured servlet web server from @TarsHttpService endpoint {}:{}", host, port);
            } catch (UnknownHostException e) {
                throw new IllegalStateException("[TARS] Failed to resolve @TarsHttpService host: " + host, e);
            }
        }
    }

    private List<String> resolveHttpServiceNames() {
        TarsServantCatalog catalog = aotCatalogProvider.getIfAvailable();
        if (catalog != null) {
            List<String> names = new ArrayList<>(catalog.httpServices().size());
            for (TarsServantCatalog.HttpServiceEntry entry : catalog.httpServices()) {
                names.add(entry.serviceName());
            }
            return names;
        }
        Map<String, Object> beans = applicationContext.getBeansWithAnnotation(TarsHttpService.class);
        List<String> names = new ArrayList<>(beans.size());
        for (Map.Entry<String, Object> entry : beans.entrySet()) {
            Class<?> targetClass = AopUtils.getTargetClass(entry.getValue());
            TarsHttpService ann = AnnotatedElementUtils.findMergedAnnotation(targetClass, TarsHttpService.class);
            if (ann != null) {
                String name = StringUtils.hasText(ann.value()) ? ann.value() : ann.name();
                if (StringUtils.hasText(name)) {
                    names.add(name);
                }
            }
        }
        return names;
    }
}
