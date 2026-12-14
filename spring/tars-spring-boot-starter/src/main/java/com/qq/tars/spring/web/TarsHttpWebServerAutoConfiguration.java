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

import com.qq.tars.spring.TarsAutoConfiguration;
import com.qq.tars.spring.server.TarsServantCatalog;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.server.servlet.ConfigurableServletWebServerFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;

/**
 * Optional Spring Boot 4.2 servlet web server auto-configuration for {@code @TarsHttpService}.
 * Only activates when Spring WebMVC / Servlet web server support is present on the classpath.
 */
@AutoConfiguration(after = TarsAutoConfiguration.class)
@ConditionalOnClass(ConfigurableServletWebServerFactory.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "tars", name = "enabled", havingValue = "true", matchIfMissing = true)
public class TarsHttpWebServerAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public TarsHttpWebServerCustomizer tarsHttpWebServerCustomizer(
            ApplicationContext applicationContext,
            ObjectProvider<TarsServantCatalog> aotCatalogProvider) {
        return new TarsHttpWebServerCustomizer(applicationContext, aotCatalogProvider);
    }
}
