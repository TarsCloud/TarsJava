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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.env.PropertiesPropertySourceLoader;
import org.springframework.boot.env.PropertySourceLoader;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.aot.AotApplicationContextInitializer;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.NativeDetector;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;
import org.springframework.core.convert.support.ConfigurableConversionService;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.SimpleCommandLinePropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Spring Boot 4.2 + Spring Framework 7.1 application launcher supporting both GraalVM 25+
 * and GraalVM 21 Native Image runtimes with zero runtime reflection.
 *
 * <ul>
 *   <li>On the JVM or inside GraalVM Native Image running Java 25+, delegates directly to
 *       {@link SpringApplication#run(Class, String...)}.</li>
 *   <li>Inside GraalVM Native Image running Java &lt; 25 (e.g. Oracle GraalVM 21 LTS), where
 *       Spring Boot 4's {@link SpringApplication} enforces a minimum Java 25 native check,
 *       boots Spring Framework 7.1's {@link GenericApplicationContext} directly via the
 *       AOT-generated {@code <PrimarySource>__ApplicationContextInitializer}, attaches Spring
 *       Boot's {@link ConfigurationPropertySources}, loads CLI flags + env vars +
 *       {@code application.{yml,yaml,properties}}, executes {@link ApplicationRunner} /
 *       {@link CommandLineRunner} beans, and installs the graceful shutdown hook.</li>
 * </ul>
 */
public final class TarsSpringApplication {

    private static final Logger log = LoggerFactory.getLogger(TarsSpringApplication.class);

    private static final String AOT_INITIALIZER_SUFFIX = "__ApplicationContextInitializer";

    private TarsSpringApplication() {
    }

    /**
     * Launch a Tars Spring Boot 4 application.
     */
    public static ConfigurableApplicationContext run(Class<?> primarySource, String... args) {
        return run(primarySource, null, args);
    }

    /**
     * Launch a Tars Spring Boot 4 application with an optional explicit zero-reflection AOT
     * {@link ApplicationContextInitializer} supplier used on GraalVM Native Image &lt; Java 25.
     */
    public static ConfigurableApplicationContext run(
            Class<?> primarySource,
            Supplier<ApplicationContextInitializer<GenericApplicationContext>> aotInitializerSupplier,
            String... args) {
        Objects.requireNonNull(primarySource, "primarySource");
        String[] safeArgs = args != null ? args : new String[0];
        if (!NativeDetector.inNativeImage() || Runtime.version().feature() >= 25) {
            return SpringApplication.run(primarySource, safeArgs);
        }
        return runNativeAotContext(primarySource, aotInitializerSupplier, safeArgs);
    }

    /**
     * Boot a Spring Framework 7.1 AOT {@link GenericApplicationContext} directly with Spring Boot's
     * relaxed property binding, YAML/properties loaders, CLI argument parsing, runners, and shutdown hook.
     */
    public static ConfigurableApplicationContext runNativeAotContext(
            Class<?> primarySource,
            Supplier<ApplicationContextInitializer<GenericApplicationContext>> aotInitializerSupplier,
            String... args) {
        Objects.requireNonNull(primarySource, "primarySource");
        String[] safeArgs = args != null ? args : new String[0];
        long startNanos = System.nanoTime();

        StandardEnvironment environment = createEnvironment(primarySource.getClassLoader(), safeArgs);
        ApplicationArguments applicationArguments = new DefaultApplicationArguments(safeArgs);

        GenericApplicationContext context = new GenericApplicationContext();
        context.setEnvironment(environment);
        context.getDefaultListableBeanFactory().setConversionService(
                ApplicationConversionService.getSharedInstance());
        context.getBeanFactory().registerSingleton("springApplicationArguments", applicationArguments);

        ApplicationContextInitializer<GenericApplicationContext> initializer =
                resolveAotInitializer(primarySource, aotInitializerSupplier);
        initializer.initialize(context);

        context.registerShutdownHook();
        context.refresh();

        callRunners(context, applicationArguments);

        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        log.info(
                "Started {} in {} seconds (Spring Framework 7.1 AOT Native on Java {})",
                primarySource.getSimpleName(),
                String.format("%.3f", elapsedMs / 1000.0),
                Runtime.version());
        return context;
    }

    private static ApplicationContextInitializer<GenericApplicationContext> resolveAotInitializer(
            Class<?> primarySource,
            Supplier<ApplicationContextInitializer<GenericApplicationContext>> aotInitializerSupplier) {
        if (aotInitializerSupplier != null) {
            ApplicationContextInitializer<GenericApplicationContext> supplied = aotInitializerSupplier.get();
            if (supplied != null) {
                return supplied;
            }
        }
        String initializerClassName = primarySource.getName() + AOT_INITIALIZER_SUFFIX;
        return AotApplicationContextInitializer.forInitializerClasses(initializerClassName);
    }

    static StandardEnvironment createEnvironment(ClassLoader classLoader, String[] args) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.setConversionService(
                (ConfigurableConversionService) ApplicationConversionService.getSharedInstance());
        MutablePropertySources propertySources = environment.getPropertySources();

        if (args != null && args.length > 0) {
            propertySources.addFirst(new SimpleCommandLinePropertySource(args));
        }

        List<PropertySourceLoader> loaders = createPropertySourceLoaders();
        ClassLoader effectiveLoader = classLoader != null ? classLoader : ClassUtils.getDefaultClassLoader();

        // Load profile-specific files first (higher priority) if spring.profiles.active is set via CLI/env/sysprop,
        // then load default application.{properties,yml,yaml}.
        List<PropertySource<?>> configSources = new ArrayList<>();
        String activeProfilesProp = environment.getProperty("spring.profiles.active");
        if (StringUtils.hasText(activeProfilesProp)) {
            for (String profile : StringUtils.commaDelimitedListToStringArray(activeProfilesProp)) {
                String trimmed = profile.trim();
                if (!trimmed.isEmpty()) {
                    loadApplicationConfigs("application-" + trimmed, effectiveLoader, loaders, configSources);
                }
            }
        }
        loadApplicationConfigs("application", effectiveLoader, loaders, configSources);

        for (PropertySource<?> ps : configSources) {
            propertySources.addLast(ps);
        }

        // If spring.profiles.active was declared inside application.yml itself, load those profiles ahead of base config
        if (!StringUtils.hasText(activeProfilesProp)) {
            String yamlProfiles = environment.getProperty("spring.profiles.active");
            if (StringUtils.hasText(yamlProfiles)) {
                List<PropertySource<?>> profileSources = new ArrayList<>();
                for (String profile : StringUtils.commaDelimitedListToStringArray(yamlProfiles)) {
                    String trimmed = profile.trim();
                    if (!trimmed.isEmpty()) {
                        loadApplicationConfigs("application-" + trimmed, effectiveLoader, loaders, profileSources);
                    }
                }
                for (PropertySource<?> ps : profileSources) {
                    if (propertySources.contains(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME)) {
                        propertySources.addAfter(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, ps);
                    } else {
                        propertySources.addLast(ps);
                    }
                }
            }
        }

        ConfigurationPropertySources.attach(environment);
        return environment;
    }

    private static List<PropertySourceLoader> createPropertySourceLoaders() {
        List<PropertySourceLoader> loaders = new ArrayList<>(2);
        loaders.add(new PropertiesPropertySourceLoader());
        if (ClassUtils.isPresent("org.yaml.snakeyaml.Yaml", TarsSpringApplication.class.getClassLoader())) {
            loaders.add(new YamlPropertySourceLoader());
        }
        return loaders;
    }

    private static void loadApplicationConfigs(
            String baseName,
            ClassLoader classLoader,
            List<PropertySourceLoader> loaders,
            List<PropertySource<?>> target) {
        // External locations take precedence over classpath locations, matching Spring Boot convention
        String[] fileDirs = { "config/", "" };
        for (String dir : fileDirs) {
            for (PropertySourceLoader loader : loaders) {
                for (String ext : loader.getFileExtensions()) {
                    Path path = Path.of(dir + baseName + "." + ext);
                    if (Files.isRegularFile(path)) {
                        loadResource("file:" + path, new FileSystemResource(path), loader, target);
                    }
                }
            }
        }
        String[] cpDirs = { "config/", "" };
        for (String dir : cpDirs) {
            for (PropertySourceLoader loader : loaders) {
                for (String ext : loader.getFileExtensions()) {
                    String location = dir + baseName + "." + ext;
                    Resource resource = new ClassPathResource(location, classLoader);
                    if (resource.exists()) {
                        loadResource("classpath:" + location, resource, loader, target);
                    }
                }
            }
        }
    }

    private static void loadResource(
            String name,
            Resource resource,
            PropertySourceLoader loader,
            List<PropertySource<?>> target) {
        try {
            List<PropertySource<?>> loaded = loader.load(name, resource);
            if (loaded != null) {
                target.addAll(loaded);
            }
        } catch (IOException e) {
            throw new IllegalStateException("[TARS] Failed to load Spring configuration resource: " + name, e);
        }
    }

    private static void callRunners(ConfigurableApplicationContext context, ApplicationArguments args) {
        List<Object> runners = new ArrayList<>();
        runners.addAll(context.getBeansOfType(ApplicationRunner.class).values());
        runners.addAll(context.getBeansOfType(CommandLineRunner.class).values());
        AnnotationAwareOrderComparator.sort(runners);
        for (Object runner : runners) {
            try {
                if (runner instanceof ApplicationRunner appRunner) {
                    appRunner.run(args);
                } else if (runner instanceof CommandLineRunner cmdRunner) {
                    cmdRunner.run(args.getSourceArgs());
                }
            } catch (Exception e) {
                throw new IllegalStateException("[TARS] Failed to execute runner " + runner.getClass().getName(), e);
            }
        }
    }
}
