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

import com.qq.tars.spring.annotation.TarsHttpService;
import com.qq.tars.spring.annotation.TarsServant;
import org.springframework.aot.generate.GeneratedMethod;
import org.springframework.aot.generate.GenerationContext;
import org.springframework.beans.factory.aot.BeanFactoryInitializationAotContribution;
import org.springframework.beans.factory.aot.BeanFactoryInitializationAotProcessor;
import org.springframework.beans.factory.aot.BeanFactoryInitializationCode;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.javapoet.CodeBlock;
import org.springframework.util.StringUtils;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.List;

/**
 * Spring Framework 7 {@link BeanFactoryInitializationAotProcessor} that discovers all
 * {@link TarsServant} and {@link TarsHttpService} beans at AOT build time and emits
 * zero-reflection registration code for {@link TarsServantCatalog}.
 */
public class TarsServantAotProcessor implements BeanFactoryInitializationAotProcessor {

    @Override
    public BeanFactoryInitializationAotContribution processAheadOfTime(ConfigurableListableBeanFactory beanFactory) {
        List<TarsServantCatalog.ServantEntry> servants = new ArrayList<>();
        List<TarsServantCatalog.HttpServiceEntry> httpServices = new ArrayList<>();

        for (String beanName : beanFactory.getBeanDefinitionNames()) {
            TarsServant servantAnn = beanFactory.findAnnotationOnBean(beanName, TarsServant.class, false);
            if (servantAnn != null) {
                String name = StringUtils.hasText(servantAnn.value()) ? servantAnn.value() : servantAnn.name();
                servants.add(new TarsServantCatalog.ServantEntry(
                        beanName,
                        name != null ? name : "",
                        servantAnn.host() != null ? servantAnn.host() : "",
                        servantAnn.port()));
            }
            TarsHttpService httpAnn = beanFactory.findAnnotationOnBean(beanName, TarsHttpService.class, false);
            if (httpAnn != null) {
                String name = StringUtils.hasText(httpAnn.value()) ? httpAnn.value() : httpAnn.name();
                httpServices.add(new TarsServantCatalog.HttpServiceEntry(
                        beanName,
                        name != null ? name : ""));
            }
        }

        return new CatalogContribution(servants, httpServices);
    }

    private static final class CatalogContribution implements BeanFactoryInitializationAotContribution {

        private final List<TarsServantCatalog.ServantEntry> servants;
        private final List<TarsServantCatalog.HttpServiceEntry> httpServices;

        CatalogContribution(
                List<TarsServantCatalog.ServantEntry> servants,
                List<TarsServantCatalog.HttpServiceEntry> httpServices) {
            this.servants = List.copyOf(servants);
            this.httpServices = List.copyOf(httpServices);
        }

        @Override
        public void applyTo(
                GenerationContext generationContext,
                BeanFactoryInitializationCode beanFactoryInitializationCode) {
            GeneratedMethod method = beanFactoryInitializationCode.getMethods()
                    .add("registerTarsServantCatalog", m -> {
                        m.addJavadoc("Register pre-discovered {@code @TarsServant} and {@code @TarsHttpService} catalog.");
                        m.addModifiers(Modifier.PRIVATE, Modifier.STATIC);
                        m.addParameter(DefaultListableBeanFactory.class, "beanFactory");
                        m.addCode(generateCode());
                    });
            beanFactoryInitializationCode.addInitializer(method.toMethodReference());
        }

        private CodeBlock generateCode() {
            CodeBlock.Builder servantsList = CodeBlock.builder();
            servantsList.add("$T.of(", List.class);
            for (int i = 0; i < servants.size(); i++) {
                if (i > 0) {
                    servantsList.add(", ");
                }
                TarsServantCatalog.ServantEntry e = servants.get(i);
                servantsList.add(
                        "new $T($S, $S, $S, $L)",
                        TarsServantCatalog.ServantEntry.class,
                        e.beanName(),
                        e.servantName(),
                        e.host(),
                        e.port());
            }
            servantsList.add(")");

            CodeBlock.Builder httpList = CodeBlock.builder();
            httpList.add("$T.of(", List.class);
            for (int i = 0; i < httpServices.size(); i++) {
                if (i > 0) {
                    httpList.add(", ");
                }
                TarsServantCatalog.HttpServiceEntry e = httpServices.get(i);
                httpList.add(
                        "new $T($S, $S)",
                        TarsServantCatalog.HttpServiceEntry.class,
                        e.beanName(),
                        e.serviceName());
            }
            httpList.add(")");

            return CodeBlock.builder()
                    .addStatement(
                            "beanFactory.registerSingleton($S, new $T($L, $L))",
                            TarsServantCatalog.BEAN_NAME,
                            TarsServantCatalog.class,
                            servantsList.build(),
                            httpList.build())
                    .build();
        }
    }
}
