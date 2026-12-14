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
package com.qq.tars.spring.bean;

import com.qq.tars.client.Communicator;
import com.qq.tars.client.CommunicatorFactory;
import com.qq.tars.register.RegisterHandler;
import com.qq.tars.register.RegisterManager;
import com.qq.tars.spring.client.TarsClientInjectionPostProcessor;
import com.qq.tars.spring.config.TarsClientProperties;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Spring Cloud Tars client post-processor extending {@link TarsClientInjectionPostProcessor}.
 *
 * <p>Uses {@link CommunicatorFactory#setCommunicator(Communicator)} directly (no {@code BeanAccessor}
 * or {@code sun.misc.Unsafe}) and delegates {@code @TarsClient} injection to the starter's
 * zero-reflection AOT-capable {@link TarsClientInjectionPostProcessor}.
 */
public class TarsClientBeanPostProcessor extends TarsClientInjectionPostProcessor implements InitializingBean {

    private final TarsClientProperties clientProperties;
    private final ObjectProvider<RegisterHandler> registerHandlerProvider;

    public TarsClientBeanPostProcessor() {
        this(null, null);
    }

    public TarsClientBeanPostProcessor(
            TarsClientProperties clientProperties,
            ObjectProvider<RegisterHandler> registerHandlerProvider) {
        this.clientProperties = clientProperties;
        this.registerHandlerProvider = registerHandlerProvider;
    }

    @Override
    public void setBeanFactory(BeanFactory beanFactory) throws BeansException {
        super.setBeanFactory(beanFactory);
    }

    @Override
    public void afterPropertiesSet() {
        if (registerHandlerProvider != null) {
            RegisterHandler handler = registerHandlerProvider.getIfAvailable();
            if (handler != null) {
                RegisterManager.getInstance().setHandler(handler);
            }
        }
        if (clientProperties != null) {
            Communicator communicator = CommunicatorFactory.getInstance().getCommunicator(clientProperties);
            CommunicatorFactory.getInstance().setCommunicator(communicator);
        }
    }
}
