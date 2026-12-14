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

import com.qq.tars.rpc.protocol.tars.TarsProxyDescriptor;
import com.qq.tars.spring.annotation.TarsClient;
import org.springframework.aop.framework.AopProxyUtils;
import org.springframework.aop.support.AopUtils;
import org.springframework.aot.AotDetector;
import org.springframework.aot.generate.AccessControl;
import org.springframework.aot.generate.GeneratedClass;
import org.springframework.aot.generate.GeneratedMethod;
import org.springframework.aot.generate.GenerationContext;
import org.springframework.aot.hint.ExecutableMode;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.aot.BeanRegistrationAotContribution;
import org.springframework.beans.factory.aot.BeanRegistrationAotProcessor;
import org.springframework.beans.factory.aot.BeanRegistrationCode;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.beans.factory.support.RegisteredBean;
import org.springframework.core.Ordered;
import org.springframework.core.PriorityOrdered;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.javapoet.ClassName;
import org.springframework.javapoet.CodeBlock;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;
import org.springframework.util.StringUtils;

import javax.lang.model.element.Modifier;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Injects {@link TarsClient}-annotated fields and setter methods using zero-reflection static
 * {@link TarsProxyDescriptor} proxies.
 *
 * <p>Implements both {@link BeanPostProcessor} (for JVM development mode) and Spring Framework 7
 * {@link BeanRegistrationAotProcessor} (for AOT / GraalVM Native Image):
 * <ul>
 *   <li>At AOT build time, discovers every {@code @TarsClient} field/method on registered beans
 *       and generates direct Java instance-post-processor code calling
 *       {@code TarsClientSupport.createClient(registeredBean.getBeanFactory(), XxxPrx.PROXY, ...)}
 *       and assigning directly via field access or accessible setter — zero runtime reflection,
 *       zero {@code getDeclaredFields()}, and zero {@code Proxy.newProxyInstance}.</li>
 *   <li>Because {@link BeanRegistrationAotProcessor#isBeanExcludedFromAotProcessing()} defaults to
 *       {@code true}, this post-processor is completely excluded from the runtime AOT context.</li>
 * </ul>
 */
public class TarsClientInjectionPostProcessor
        implements BeanPostProcessor, BeanRegistrationAotProcessor, BeanFactoryAware, PriorityOrdered {

    private BeanFactory beanFactory;

    @Override
    public void setBeanFactory(BeanFactory beanFactory) throws BeansException {
        this.beanFactory = beanFactory;
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE - 2;
    }

    @Override
    public Object postProcessBeforeInitialization(Object bean, String beanName) throws BeansException {
        if (AotDetector.useGeneratedArtifacts()) {
            return bean;
        }
        Class<?> targetClass = AopUtils.getTargetClass(bean);
        List<InjectionPoint> points = findInjectionPoints(targetClass);
        if (points.isEmpty()) {
            return bean;
        }
        Object fieldTarget = AopProxyUtils.getSingletonTarget(bean);
        if (fieldTarget == null) {
            fieldTarget = bean;
        }
        for (InjectionPoint point : points) {
            TarsProxyDescriptor<?> descriptor = TarsClientSupport.resolveDescriptor(point.proxyType());
            Object proxy = TarsClientSupport.createClient(
                    this.beanFactory,
                    descriptor,
                    point.objName(),
                    point.setDivision(),
                    point.enableSet(),
                    point.connections(),
                    point.connectTimeout(),
                    point.syncTimeout(),
                    point.asyncTimeout(),
                    point.tcpNoDelay(),
                    point.charsetName());
            if (point.method() != null) {
                ReflectionUtils.makeAccessible(point.method());
                ReflectionUtils.invokeMethod(point.method(), bean, proxy);
            } else if (point.field() != null) {
                Method setter = findSetter(targetClass, point.field());
                if (setter != null) {
                    ReflectionUtils.makeAccessible(setter);
                    ReflectionUtils.invokeMethod(setter, bean, proxy);
                } else {
                    ReflectionUtils.makeAccessible(point.field());
                    ReflectionUtils.setField(point.field(), fieldTarget, proxy);
                }
            }
        }
        return bean;
    }

    @Override
    public BeanRegistrationAotContribution processAheadOfTime(RegisteredBean registeredBean) {
        Class<?> beanClass = ClassUtils.getUserClass(registeredBean.getBeanClass());
        List<InjectionPoint> points = findInjectionPoints(beanClass);
        if (points.isEmpty()) {
            return null;
        }
        return new AotContribution(beanClass, points);
    }

    static List<InjectionPoint> findInjectionPoints(Class<?> targetClass) {
        List<InjectionPoint> result = new ArrayList<>();
        Set<String> handledMethods = new LinkedHashSet<>();
        Class<?> current = targetClass;
        while (current != null && current != Object.class) {
            for (Field field : current.getDeclaredFields()) {
                TarsClient annotation = AnnotatedElementUtils.findMergedAnnotation(field, TarsClient.class);
                if (annotation == null) {
                    continue;
                }
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                    throw new BeanCreationException(
                            "[TARS] @TarsClient is not supported on static field: " + field);
                }
                result.add(InjectionPoint.forField(field, annotation));
            }
            for (Method method : current.getDeclaredMethods()) {
                if (method.isBridge() || method.isSynthetic()) {
                    continue;
                }
                TarsClient annotation = AnnotatedElementUtils.findMergedAnnotation(method, TarsClient.class);
                if (annotation == null) {
                    continue;
                }
                if (java.lang.reflect.Modifier.isStatic(method.getModifiers())) {
                    throw new BeanCreationException(
                            "[TARS] @TarsClient is not supported on static method: " + method);
                }
                if (method.getParameterCount() != 1) {
                    throw new BeanCreationException(
                            "[TARS] @TarsClient method must declare exactly 1 parameter: " + method);
                }
                String sig = method.getName() + "#" + method.getParameterTypes()[0].getName();
                if (handledMethods.add(sig)) {
                    result.add(InjectionPoint.forMethod(method, annotation));
                }
            }
            current = current.getSuperclass();
        }
        return result;
    }

    static Method findSetter(Class<?> targetClass, Field field) {
        String fieldName = field.getName();
        if (fieldName.isEmpty()) {
            return null;
        }
        String setterName = "set" + fieldName.substring(0, 1).toUpperCase(Locale.ROOT) + fieldName.substring(1);
        Method method = ReflectionUtils.findMethod(targetClass, setterName, field.getType());
        if (method != null && !java.lang.reflect.Modifier.isStatic(method.getModifiers())) {
            return method;
        }
        return null;
    }

    static boolean hasAccessibleStaticProxyField(Class<?> proxyType, ClassName fromClassName) {
        try {
            Field proxyField = proxyType.getField("PROXY");
            int mods = proxyField.getModifiers();
            return java.lang.reflect.Modifier.isStatic(mods)
                    && java.lang.reflect.Modifier.isPublic(mods)
                    && TarsProxyDescriptor.class.isAssignableFrom(proxyField.getType())
                    && AccessControl.forClass(proxyType).isAccessibleFrom(fromClassName);
        } catch (NoSuchFieldException e) {
            return false;
        }
    }

    record InjectionPoint(
            Field field,
            Method method,
            Class<?> proxyType,
            String objName,
            String setDivision,
            boolean enableSet,
            int connections,
            int connectTimeout,
            int syncTimeout,
            int asyncTimeout,
            boolean tcpNoDelay,
            String charsetName
    ) {
        static InjectionPoint forField(Field field, TarsClient ann) {
            return create(field, null, field.getType(), ann);
        }

        static InjectionPoint forMethod(Method method, TarsClient ann) {
            return create(null, method, method.getParameterTypes()[0], ann);
        }

        private static InjectionPoint create(Field field, Method method, Class<?> proxyType, TarsClient ann) {
            String objName = StringUtils.hasText(ann.value()) ? ann.value() : ann.name();
            if (!StringUtils.hasText(objName)) {
                throw new BeanCreationException(
                        "[TARS] @TarsClient value/name must not be empty on " + (field != null ? field : method));
            }
            return new InjectionPoint(
                    field,
                    method,
                    proxyType,
                    objName,
                    ann.setDivision(),
                    ann.enableSet(),
                    ann.connections(),
                    ann.connectTimeout(),
                    ann.syncTimeout(),
                    ann.asyncTimeout(),
                    ann.tcpNoDelay(),
                    ann.charsetName());
        }
    }

    private static final class AotContribution implements BeanRegistrationAotContribution {

        private final Class<?> targetClass;
        private final List<InjectionPoint> points;

        AotContribution(Class<?> targetClass, List<InjectionPoint> points) {
            this.targetClass = targetClass;
            this.points = points;
        }

        @Override
        public void applyTo(GenerationContext generationContext, BeanRegistrationCode beanRegistrationCode) {
            GeneratedClass generatedClass = generationContext.getGeneratedClasses()
                    .addForFeatureComponent("TarsClient", this.targetClass, type -> {
                        type.addJavadoc("Zero-reflection Tars client injection for {@link $T}.", this.targetClass);
                        type.addModifiers(Modifier.PUBLIC);
                    });
            ClassName generatedClassName = generatedClass.getName();
            boolean targetAccessible = AccessControl.forClass(this.targetClass).isAccessibleFrom(generatedClassName);
            Class<?> paramType = targetAccessible ? this.targetClass : Object.class;

            GeneratedMethod method = generatedClass.getMethods().add("apply", m -> {
                m.addJavadoc("Inject {@code @TarsClient} static proxies into {@link $T}.", this.targetClass);
                m.addModifiers(Modifier.PUBLIC, Modifier.STATIC);
                m.addParameter(RegisteredBean.class, "registeredBean");
                m.addParameter(paramType, "instance");
                m.returns(paramType);
                m.addCode(generateCode(generatedClassName, targetAccessible, generationContext.getRuntimeHints()));
            });
            beanRegistrationCode.addInstancePostProcessor(method.toMethodReference());
        }

        private CodeBlock generateCode(
                ClassName generatedClassName,
                boolean targetAccessible,
                RuntimeHints runtimeHints) {
            CodeBlock.Builder code = CodeBlock.builder();
            for (InjectionPoint point : this.points) {
                CodeBlock proxyExpr = generateCreateClientExpression(point, generatedClassName, runtimeHints);
                if (point.method() != null) {
                    Method setter = point.method();
                    if (targetAccessible && AccessControl.forMember(setter).isAccessibleFrom(generatedClassName)) {
                        code.addStatement("instance.$L($L)", setter.getName(), proxyExpr);
                    } else {
                        runtimeHints.reflection().registerMethod(setter, ExecutableMode.INVOKE);
                        code.addStatement(
                                "$T.invokeMethodReflectively(instance, $T.class, $S, $T.class, $L)",
                                TarsClientSupport.class,
                                setter.getDeclaringClass(),
                                setter.getName(),
                                point.proxyType(),
                                proxyExpr);
                    }
                } else if (point.field() != null) {
                    Field field = point.field();
                    if (targetAccessible && AccessControl.forMember(field).isAccessibleFrom(generatedClassName)) {
                        code.addStatement("instance.$L = $L", field.getName(), proxyExpr);
                    } else {
                        Method setter = findSetter(this.targetClass, field);
                        if (targetAccessible
                                && setter != null
                                && AccessControl.forMember(setter).isAccessibleFrom(generatedClassName)) {
                            code.addStatement("instance.$L($L)", setter.getName(), proxyExpr);
                        } else {
                            runtimeHints.reflection().registerField(field);
                            code.addStatement(
                                    "$T.setFieldReflectively(instance, $T.class, $S, $L)",
                                    TarsClientSupport.class,
                                    field.getDeclaringClass(),
                                    field.getName(),
                                    proxyExpr);
                        }
                    }
                }
            }
            code.addStatement("return instance");
            return code.build();
        }

        private CodeBlock generateCreateClientExpression(
                InjectionPoint point,
                ClassName generatedClassName,
                RuntimeHints runtimeHints) {
            Class<?> proxyType = point.proxyType();
            CodeBlock descriptorExpr;
            if (hasAccessibleStaticProxyField(proxyType, generatedClassName)) {
                // Direct compile-time static reference to XxxPrx.PROXY — zero reflection!
                descriptorExpr = CodeBlock.of("$T.PROXY", proxyType);
            } else {
                try {
                    Field proxyField = proxyType.getField("PROXY");
                    runtimeHints.reflection().registerField(proxyField);
                } catch (NoSuchFieldException ignored) {
                    // Proxy relies on TarsProxyRegistry registration
                }
                descriptorExpr = CodeBlock.of("$T.resolveDescriptor($T.class)", TarsClientSupport.class, proxyType);
            }
            return CodeBlock.of(
                    "$T.createClient(registeredBean.getBeanFactory(), $L, $S, $S, $L, $L, $L, $L, $L, $L, $S)",
                    TarsClientSupport.class,
                    descriptorExpr,
                    point.objName(),
                    point.setDivision(),
                    point.enableSet(),
                    point.connections(),
                    point.connectTimeout(),
                    point.syncTimeout(),
                    point.asyncTimeout(),
                    point.tcpNoDelay(),
                    point.charsetName());
        }
    }
}
