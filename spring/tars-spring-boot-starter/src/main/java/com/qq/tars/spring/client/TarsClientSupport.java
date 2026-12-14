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
package com.qq.tars.spring.client;

import com.qq.tars.client.Communicator;
import com.qq.tars.client.CommunicatorConfig;
import com.qq.tars.client.CommunicatorFactory;
import com.qq.tars.client.ServantProxyConfig;
import com.qq.tars.common.util.Constants;
import com.qq.tars.rpc.protocol.tars.TarsProxyDescriptor;
import com.qq.tars.rpc.protocol.tars.TarsProxyRegistry;
import com.qq.tars.server.config.ConfigurationManager;
import com.qq.tars.server.config.ServerConfig;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.core.env.Environment;
import org.springframework.util.ReflectionUtils;
import org.springframework.util.StringUtils;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Objects;

/**
 * Zero-reflection helper used by both Spring AOT generated client-injection code and
 * JVM runtime wiring to instantiate static Tars client proxies via {@link TarsProxyDescriptor}.
 */
public final class TarsClientSupport {

    private TarsClientSupport() {
    }

    /**
     * Create a static Tars client proxy using a {@link Communicator} and {@link TarsProxyDescriptor}.
     */
    public static <T> T createClient(
            Communicator communicator,
            TarsProxyDescriptor<T> descriptor,
            String objName) {
        return createClient(
                communicator,
                descriptor,
                objName,
                "",
                false,
                Constants.DEFAULT_CONNECTION,
                Constants.DEFAULT_CONNECTION_TIMEOUT,
                Constants.DEFAULT_SYNC_TIME,
                Constants.DEFAULT_ASYNC_TIME,
                true,
                Constants.DEFAULT_CHARSET_STRING);
    }

    /**
     * Create a static Tars client proxy using a pre-built {@link ServantProxyConfig}.
     */
    public static <T> T createClient(
            Communicator communicator,
            TarsProxyDescriptor<T> descriptor,
            ServantProxyConfig config) {
        Objects.requireNonNull(communicator, "communicator");
        Objects.requireNonNull(descriptor, "descriptor");
        Objects.requireNonNull(config, "config");
        return communicator.stringToProxy(descriptor, config);
    }

    /**
     * Create a static Tars client proxy from explicit {@code @TarsClient} parameters.
     */
    public static <T> T createClient(
            Communicator communicator,
            TarsProxyDescriptor<T> descriptor,
            String objName,
            String setDivision,
            boolean enableSet,
            int connections,
            int connectTimeout,
            int syncTimeout,
            int asyncTimeout,
            boolean tcpNoDelay,
            String charsetName) {
        Objects.requireNonNull(communicator, "communicator");
        Objects.requireNonNull(descriptor, "descriptor");
        ServantProxyConfig config = buildProxyConfig(
                communicator,
                objName,
                setDivision,
                enableSet,
                connections,
                connectTimeout,
                syncTimeout,
                asyncTimeout,
                tcpNoDelay,
                charsetName);
        return communicator.stringToProxy(descriptor, config);
    }

    /**
     * Resolve placeholders and {@link Communicator} from {@code beanFactory}, then create the
     * static Tars client proxy via {@link TarsProxyDescriptor}. Called directly by Spring AOT
     * generated code with zero runtime reflection.
     */
    public static <T> T createClient(
            BeanFactory beanFactory,
            TarsProxyDescriptor<T> descriptor,
            String objName,
            String setDivision,
            boolean enableSet,
            int connections,
            int connectTimeout,
            int syncTimeout,
            int asyncTimeout,
            boolean tcpNoDelay,
            String charsetName) {
        String resolvedObjName = resolvePlaceholders(beanFactory, objName);
        String resolvedSetDivision = resolvePlaceholders(beanFactory, setDivision);
        String resolvedCharset = resolvePlaceholders(beanFactory, charsetName);
        Communicator communicator = resolveCommunicator(beanFactory);
        return createClient(
                communicator,
                descriptor,
                resolvedObjName,
                resolvedSetDivision,
                enableSet,
                connections,
                connectTimeout,
                syncTimeout,
                asyncTimeout,
                tcpNoDelay,
                resolvedCharset);
    }

    public static ServantProxyConfig buildProxyConfig(
            Communicator communicator,
            String objName,
            String setDivision,
            boolean enableSet,
            int connections,
            int connectTimeout,
            int syncTimeout,
            int asyncTimeout,
            boolean tcpNoDelay,
            String charsetName) {
        if (!StringUtils.hasText(objName)) {
            throw new IllegalArgumentException("[TARS] @TarsClient target objName must not be empty");
        }
        ServantProxyConfig config = new ServantProxyConfig(objName.trim());
        CommunicatorConfig commCfg = resolveCommunicatorConfig(communicator);
        if (commCfg != null) {
            String moduleName = StringUtils.hasText(commCfg.getModuleName())
                    ? commCfg.getModuleName()
                    : Constants.DEFAULT_MODULE_NAME;
            String masterSet = commCfg.getSetDivision() != null ? commCfg.getSetDivision() : "";
            config.setModuleName(moduleName, commCfg.isEnableSet(), masterSet);
            if (StringUtils.hasText(commCfg.getSetDivision())) {
                config.setSetDivision(commCfg.getSetDivision());
            }
        }
        if (StringUtils.hasText(setDivision)) {
            config.setSetDivision(setDivision.trim());
            config.setEnableSet(true);
        } else if (enableSet) {
            config.setEnableSet(true);
        }
        if (connections > 0) {
            config.setConnections(connections);
        }
        if (connectTimeout > 0) {
            config.setConnectTimeout(connectTimeout);
        }
        if (syncTimeout > 0) {
            config.setSyncTimeout(syncTimeout);
        }
        if (asyncTimeout > 0) {
            config.setAsyncTimeout(asyncTimeout);
        }
        config.setTcpNoDelay(tcpNoDelay);
        if (StringUtils.hasText(charsetName)) {
            config.setCharsetName(charsetName.trim());
        }
        return config;
    }

    public static Communicator resolveCommunicator(BeanFactory beanFactory) {
        if (beanFactory != null) {
            try {
                return beanFactory.getBean(Communicator.class);
            } catch (BeansException ignored) {
                // Fall back to CommunicatorFactory
            }
        }
        Communicator existing = CommunicatorFactory.getInstance().getCommunicator();
        if (existing != null) {
            return existing;
        }
        CommunicatorConfig cfg = ConfigurationManager.getInstance().getCommunicatorConfig();
        if (cfg == null) {
            cfg = new CommunicatorConfig();
        }
        Communicator created = CommunicatorFactory.getInstance().getCommunicator(cfg);
        CommunicatorFactory.getInstance().setCommunicator(created);
        return created;
    }

    /**
     * Resolve the static {@link TarsProxyDescriptor} for {@code proxyType} without creating any
     * dynamic JDK proxy. Checks {@link TarsProxyRegistry} first (zero reflection), then reads
     * the {@code tarsc}-generated {@code public static final TarsProxyDescriptor PROXY} constant
     * in JVM mode if the proxy interface has not been initialized yet.
     */
    @SuppressWarnings("unchecked")
    public static <T> TarsProxyDescriptor<T> resolveDescriptor(Class<T> proxyType) {
        Objects.requireNonNull(proxyType, "proxyType");
        TarsProxyDescriptor<T> descriptor = TarsProxyRegistry.getInstance().get(proxyType);
        if (descriptor != null) {
            return descriptor;
        }
        try {
            Field proxyField = proxyType.getField("PROXY");
            if (Modifier.isStatic(proxyField.getModifiers())
                    && TarsProxyDescriptor.class.isAssignableFrom(proxyField.getType())) {
                Object value = proxyField.get(null);
                if (value instanceof TarsProxyDescriptor<?>) {
                    return (TarsProxyDescriptor<T>) value;
                }
            }
        } catch (NoSuchFieldException | IllegalAccessException e) {
            throw new IllegalStateException(
                    "[TARS] Proxy interface " + proxyType.getName()
                            + " does not expose a public static TarsProxyDescriptor PROXY field and is not registered in TarsProxyRegistry.",
                    e);
        }
        throw new IllegalStateException(
                "[TARS] No TarsProxyDescriptor found for " + proxyType.getName());
    }

    /**
     * Fallback helper used only when a {@code @TarsClient} field is {@code private} with no accessible setter.
     */
    public static void setFieldReflectively(Object target, Class<?> declaringClass, String fieldName, Object value) {
        Field field = ReflectionUtils.findField(declaringClass, fieldName);
        if (field == null) {
            throw new BeanCreationException(
                    "[TARS] Unable to locate @TarsClient field '" + fieldName + "' on " + declaringClass.getName());
        }
        ReflectionUtils.makeAccessible(field);
        ReflectionUtils.setField(field, target, value);
    }

    /**
     * Fallback helper used only when a {@code @TarsClient} setter method is non-accessible.
     */
    public static void invokeMethodReflectively(
            Object target,
            Class<?> declaringClass,
            String methodName,
            Class<?> paramType,
            Object value) {
        Method method = ReflectionUtils.findMethod(declaringClass, methodName, paramType);
        if (method == null) {
            throw new BeanCreationException(
                    "[TARS] Unable to locate @TarsClient method '" + methodName + "' on " + declaringClass.getName());
        }
        ReflectionUtils.makeAccessible(method);
        ReflectionUtils.invokeMethod(method, target, value);
    }

    private static CommunicatorConfig resolveCommunicatorConfig(Communicator communicator) {
        if (communicator != null && communicator.getCommunicatorConfig() != null) {
            return communicator.getCommunicatorConfig();
        }
        CommunicatorConfig commCfg = ConfigurationManager.getInstance().getCommunicatorConfig();
        if (commCfg != null) {
            return commCfg;
        }
        ServerConfig serverCfg = ConfigurationManager.getInstance().getServerConfig();
        return serverCfg != null ? serverCfg.getCommunicatorConfig() : null;
    }

    public static String resolvePlaceholders(BeanFactory beanFactory, String value) {
        if (!StringUtils.hasText(value) || beanFactory == null) {
            return value;
        }
        if (beanFactory instanceof ConfigurableBeanFactory cbf) {
            String resolved = cbf.resolveEmbeddedValue(value);
            return resolved != null ? resolved : value;
        }
        try {
            Environment env = beanFactory.getBean(Environment.class);
            return env.resolvePlaceholders(value);
        } catch (BeansException ignored) {
            return value;
        }
    }
}
