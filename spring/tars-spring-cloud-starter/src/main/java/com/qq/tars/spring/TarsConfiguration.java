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
import com.qq.tars.client.CommunicatorFactory;
import com.qq.tars.register.RegisterHandler;
import com.qq.tars.register.RegisterManager;
import com.qq.tars.server.config.ConfigurationManager;
import com.qq.tars.spring.bean.TarsClientBeanPostProcessor;
import com.qq.tars.spring.config.TarsClientProperties;
import com.qq.tars.spring.config.TarsServerProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Spring Boot 4.2 / Spring Cloud 5.1 auto-configuration for Tars Cloud client and server properties.
 */
@AutoConfiguration(before = TarsAutoConfiguration.class)
@EnableConfigurationProperties({ TarsServerProperties.class, TarsClientProperties.class })
public class TarsConfiguration {

    @Bean(destroyMethod = "")
    @ConditionalOnMissingBean
    public Communicator tarsCloudCommunicator(
            TarsClientProperties clientProperties,
            ObjectProvider<RegisterHandler> registerHandlerProvider) {
        RegisterHandler handler = registerHandlerProvider.getIfAvailable();
        if (handler != null) {
            RegisterManager.getInstance().setHandler(handler);
        }
        ConfigurationManager.getInstance().setCommunicatorConfig(clientProperties);
        Communicator communicator = CommunicatorFactory.getInstance().getCommunicator(clientProperties);
        CommunicatorFactory.getInstance().setCommunicator(communicator);
        return communicator;
    }

    @Bean
    @ConditionalOnMissingBean
    public static TarsClientBeanPostProcessor tarsClientBeanPostProcessor() {
        return new TarsClientBeanPostProcessor();
    }
}
