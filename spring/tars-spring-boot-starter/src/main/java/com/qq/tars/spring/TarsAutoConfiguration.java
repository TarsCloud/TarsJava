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
package com.qq.tars.spring;

import com.qq.tars.client.Communicator;
import com.qq.tars.client.CommunicatorConfig;
import com.qq.tars.client.CommunicatorFactory;
import com.qq.tars.server.config.ConfigurationManager;
import com.qq.tars.server.config.ServerConfig;
import com.qq.tars.spring.client.TarsClientInjectionPostProcessor;
import com.qq.tars.spring.config.TarsProperties;
import com.qq.tars.spring.server.TarsServantAotProcessor;
import com.qq.tars.spring.server.TarsServantCatalog;
import com.qq.tars.spring.server.TarsServerCustomizer;
import com.qq.tars.spring.server.TarsSpringServerLifecycle;
import com.qq.tars.support.config.ConfigHelper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

/**
 * Spring Boot 4.2 Native AOT auto-configuration for Tars RPC servers and clients.
 *
 * <p>Uses {@code proxyBeanMethods = false} (implied by {@link AutoConfiguration}), record-based
 * {@link TarsProperties}, zero-reflection {@link TarsSpringServerLifecycle}, and compile-time AOT
 * code generation for {@code @TarsServant} and {@code @TarsClient}.
 */
@AutoConfiguration
@ConditionalOnProperty(prefix = "tars", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(TarsProperties.class)
public class TarsAutoConfiguration {

    @Bean(destroyMethod = "")
    @ConditionalOnMissingBean
    public Communicator tarsCommunicator(TarsProperties properties, Environment environment) {
        String configFile = TarsSpringServerLifecycle.resolveConfigFile(properties, environment);
        CommunicatorConfig commCfg;
        if (StringUtils.hasText(configFile)) {
            ServerConfig loaded = TarsSpringServerLifecycle.loadServerConfig(configFile, null);
            ConfigurationManager.getInstance().setServerConfig(loaded);
            commCfg = loaded.getCommunicatorConfig();
            if (commCfg == null) {
                commCfg = properties.toCommunicatorConfig();
                loaded.setCommunicatorConfig(commCfg);
            }
        } else {
            commCfg = properties.toCommunicatorConfig();
            if (ConfigurationManager.getInstance().getServerConfig() == null) {
                ServerConfig defaultServerCfg = new ServerConfig();
                defaultServerCfg.setApplication(properties.app());
                defaultServerCfg.setServerName(properties.server());
                defaultServerCfg.setLocalIP(properties.host());
                defaultServerCfg.setCommunicatorConfig(commCfg);
                ConfigurationManager.getInstance().setServerConfig(defaultServerCfg);
            }
        }
        ConfigurationManager.getInstance().setCommunicatorConfig(commCfg);
        Communicator communicator = CommunicatorFactory.getInstance().getCommunicator(commCfg);
        CommunicatorFactory.getInstance().setCommunicator(communicator);
        return communicator;
    }

    @Bean
    @ConditionalOnMissingBean
    public static TarsClientInjectionPostProcessor tarsClientInjectionPostProcessor() {
        return new TarsClientInjectionPostProcessor();
    }

    @Bean
    @ConditionalOnMissingBean
    public static TarsServantAotProcessor tarsServantAotProcessor() {
        return new TarsServantAotProcessor();
    }

    @Bean
    @ConditionalOnMissingBean
    public ConfigHelper tarsConfigHelper() {
        return ConfigHelper.getInstance();
    }

    @Bean
    @ConditionalOnMissingBean
    public TarsSpringServerLifecycle tarsSpringServerLifecycle(
            ApplicationContext applicationContext,
            TarsProperties properties,
            Environment environment,
            Communicator communicator,
            ObjectProvider<TarsServantCatalog> aotCatalogProvider,
            ObjectProvider<TarsServerCustomizer> customizersProvider) {
        return new TarsSpringServerLifecycle(
                applicationContext,
                properties,
                environment,
                communicator,
                aotCatalogProvider,
                customizersProvider);
    }
}
