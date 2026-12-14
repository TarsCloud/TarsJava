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
import com.qq.tars.client.ServantProxy;
import com.qq.tars.client.rpc.Request;
import com.qq.tars.client.rpc.Response;
import com.qq.tars.common.Filter;
import com.qq.tars.common.FilterChain;
import com.qq.tars.server.core.AppContextEvent;
import com.qq.tars.server.core.AppContextListener;
import com.qq.tars.server.core.AppServantEvent;
import com.qq.tars.spring.annotation.EnableTarsServer;
import com.qq.tars.spring.annotation.TarsClient;
import com.qq.tars.spring.annotation.TarsHttpService;
import com.qq.tars.spring.annotation.TarsListener;
import com.qq.tars.spring.annotation.TarsServant;
import com.qq.tars.spring.aot.TarsSpringRuntimeHints;
import com.qq.tars.spring.client.TarsClientFactoryBean;
import com.qq.tars.spring.client.TarsClientSupport;
import com.qq.tars.spring.config.TarsProperties;
import com.qq.tars.spring.server.TarsFilterRegistration;
import com.qq.tars.spring.server.TarsServantCatalog;
import com.qq.tars.spring.server.TarsSpringServerLifecycle;
import org.junit.jupiter.api.Test;
import org.springframework.aot.generate.NameGenerator;
import org.springframework.aot.generate.DefaultGenerationContext;
import org.springframework.aot.generate.GeneratedFiles;
import org.springframework.aot.generate.InMemoryGeneratedFiles;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.TypeReference;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.aot.ApplicationContextAotGenerator;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.javapoet.ClassName;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

public class TarsSpringBootStarterTest {

    @TarsServant("HelloObj")
    public static class HelloServantBean implements TestHelloServant {
        @Override
        public String hello(int no, String name) {
            return "spring4-hello:" + no + ":" + name;
        }
    }

    @TarsListener
    static class RecordingAppListener implements AppContextListener {
        final AtomicInteger contextStarted = new AtomicInteger();
        final AtomicInteger servantStarted = new AtomicInteger();

        @Override
        public void appContextStarted(AppContextEvent event) {
            contextStarted.incrementAndGet();
        }

        @Override
        public void appServantStarted(AppServantEvent event) {
            servantStarted.incrementAndGet();
        }
    }

    static class CountingServerFilter implements Filter {
        final AtomicInteger invocations = new AtomicInteger();

        @Override
        public void init() {
        }

        @Override
        public void doFilter(Request request, Response response, FilterChain chain) throws Throwable {
            invocations.incrementAndGet();
            chain.doFilter(request, response);
        }

        @Override
        public CompletableFuture<Response> doFilter(Request request, FilterChain chain) throws Throwable {
            invocations.incrementAndGet();
            return chain.doFilter(request);
        }

        @Override
        public void destroy() {
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTarsServer
    static class ServerTestConfig {
        @Bean
        HelloServantBean helloServantBean() {
            return new HelloServantBean();
        }

        @Bean
        RecordingAppListener recordingAppListener() {
            return new RecordingAppListener();
        }

        @Bean
        CountingServerFilter countingServerFilter() {
            return new CountingServerFilter();
        }

        @Bean
        TarsFilterRegistration countingFilterRegistration(CountingServerFilter filter) {
            return TarsFilterRegistration.server(filter);
        }
    }

    public static class PackageFieldClientBean {
        @TarsClient("${test.hello.endpoint}")
        public TestHelloPrx helloPrx;
    }

    public static class SetterMethodClientBean {
        private TestHelloPrx prx;

        @TarsClient("${test.hello.endpoint}")
        public void bindHelloPrx(TestHelloPrx prx) {
            this.prx = prx;
        }

        public TestHelloPrx getPrx() {
            return prx;
        }
    }

    public static class PrivateFieldWithSetterClientBean {
        @TarsClient("${test.hello.endpoint}")
        private TestHelloPrx helloPrx;

        public void setHelloPrx(TestHelloPrx helloPrx) {
            this.helloPrx = helloPrx;
        }

        public TestHelloPrx getHelloPrx() {
            return helloPrx;
        }
    }

    static class ConstructorInjectedService {
        private final TestHelloPrx helloPrx;

        ConstructorInjectedService(TestHelloPrx helloPrx) {
            this.helloPrx = helloPrx;
        }

        String call(int no, String name) {
            return helloPrx.hello(no, name);
        }
    }

    @TarsHttpService("HttpObj")
    public static class SampleHttpEndpoint {
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTarsServer
    static class ClientTestConfig {
        @Bean
        PackageFieldClientBean packageFieldClientBean() {
            return new PackageFieldClientBean();
        }

        @Bean
        SetterMethodClientBean setterMethodClientBean() {
            return new SetterMethodClientBean();
        }

        @Bean
        PrivateFieldWithSetterClientBean privateFieldWithSetterClientBean() {
            return new PrivateFieldWithSetterClientBean();
        }

        @Bean
        TarsClientFactoryBean<TestHelloPrx> helloPrxFactoryBean(Communicator communicator) {
            return new TarsClientFactoryBean<>(communicator, TestHelloPrx.PROXY, "${test.hello.endpoint}")
                    .setConnections(1);
        }

        @Bean
        ConstructorInjectedService constructorInjectedService(TestHelloPrx helloPrx) {
            return new ConstructorInjectedService(helloPrx);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTarsServer
    public static class CombinedAotConfig {
        @Bean
        public HelloServantBean helloServantBean() {
            return new HelloServantBean();
        }

        @Bean
        public SampleHttpEndpoint sampleHttpEndpoint() {
            return new SampleHttpEndpoint();
        }

        @Bean
        public PackageFieldClientBean packageFieldClientBean() {
            return new PackageFieldClientBean();
        }

        @Bean
        public SetterMethodClientBean setterMethodClientBean() {
            return new SetterMethodClientBean();
        }

        @Bean
        public PrivateFieldWithSetterClientBean privateFieldWithSetterClientBean() {
            return new PrivateFieldWithSetterClientBean();
        }
    }

    @Test
    void testTarsPropertiesDefaultsAndBinding() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(TarsAutoConfiguration.class))
                .withPropertyValues(
                        "tars.app=DemoApp",
                        "tars.server=DemoServer",
                        "tars.host=127.0.0.1",
                        "tars.port=0",
                        "tars.threads=8",
                        "tars.keep-alive=false",
                        "tars.client.sync-invoke-timeout=5000")
                .run(context -> {
                    TarsProperties props = context.getBean(TarsProperties.class);
                    assertThat(props.enabled()).isTrue();
                    assertThat(props.app()).isEqualTo("DemoApp");
                    assertThat(props.server()).isEqualTo("DemoServer");
                    assertThat(props.host()).isEqualTo("127.0.0.1");
                    assertThat(props.port()).isEqualTo(0);
                    assertThat(props.threads()).isEqualTo(8);
                    assertThat(props.keepAlive()).isFalse();
                    assertThat(props.client().syncInvokeTimeout()).isEqualTo(5000);
                    assertThat(context.getBean(Communicator.class)).isNotNull();
                    // No servants registered => lifecycle did not open a server socket
                    assertThat(context.getBean(TarsSpringServerLifecycle.class).isRunning()).isFalse();
                });
    }

    @Test
    void testServantStartupRpcFilterListenerAndClientInjectionEndToEnd() throws Exception {
        try (ConfigurableApplicationContext serverCtx = new SpringApplicationBuilder(ServerTestConfig.class)
                .web(WebApplicationType.NONE)
                .properties(
                        "tars.app=BootApp",
                        "tars.server=BootServer",
                        "tars.host=127.0.0.1",
                        "tars.port=0",
                        "tars.keep-alive=false")
                .run()) {

            TarsSpringServerLifecycle lifecycle = serverCtx.getBean(TarsSpringServerLifecycle.class);
            assertThat(lifecycle.isRunning()).isTrue();
            int port = lifecycle.getBoundPort();
            assertThat(port).isGreaterThan(0);
            assertThat(lifecycle.getRegisteredServants()).containsExactly("BootApp.BootServer.HelloObj");

            RecordingAppListener listener = serverCtx.getBean(RecordingAppListener.class);
            assertThat(listener.servantStarted.get()).isEqualTo(1);
            assertThat(listener.contextStarted.get()).isEqualTo(1);

            String endpoint = "BootApp.BootServer.HelloObj@tcp -h 127.0.0.1 -p " + port + " -t 5000";

            // Direct proxy call via TarsClientSupport
            Communicator comm = serverCtx.getBean(Communicator.class);
            TestHelloPrx directPrx = TarsClientSupport.createClient(comm, TestHelloPrx.PROXY, endpoint);
            try {
                assertThat(directPrx.hello(1, "direct")).isEqualTo("spring4-hello:1:direct");
                assertThat(directPrx.promise_hello(2, "promise").get(3, TimeUnit.SECONDS))
                        .isEqualTo("spring4-hello:2:promise");
            } finally {
                ((ServantProxy) directPrx).destroy();
            }

            // Client Spring Boot context testing @TarsClient field, setter, private+setter, and FactoryBean
            try (ConfigurableApplicationContext clientCtx = new SpringApplicationBuilder(ClientTestConfig.class)
                    .web(WebApplicationType.NONE)
                    .properties(
                            "tars.app=ClientApp",
                            "tars.server=ClientServer",
                            "tars.keep-alive=false",
                            "test.hello.endpoint=" + endpoint)
                    .run()) {

                assertThat(clientCtx.getBean(TarsSpringServerLifecycle.class).isRunning()).isFalse();

                PackageFieldClientBean pkgBean = clientCtx.getBean(PackageFieldClientBean.class);
                SetterMethodClientBean setterBean = clientCtx.getBean(SetterMethodClientBean.class);
                PrivateFieldWithSetterClientBean privBean = clientCtx.getBean(PrivateFieldWithSetterClientBean.class);
                ConstructorInjectedService ctorService = clientCtx.getBean(ConstructorInjectedService.class);

                assertThat(pkgBean.helloPrx).isNotNull();
                assertThat(setterBean.getPrx()).isNotNull();
                assertThat(privBean.getHelloPrx()).isNotNull();

                assertThat(pkgBean.helloPrx.hello(10, "pkg-field")).isEqualTo("spring4-hello:10:pkg-field");
                assertThat(setterBean.getPrx().hello(20, "setter-method")).isEqualTo("spring4-hello:20:setter-method");
                assertThat(privBean.getHelloPrx().hello(30, "priv-setter")).isEqualTo("spring4-hello:30:priv-setter");
                assertThat(ctorService.call(40, "factory-bean")).isEqualTo("spring4-hello:40:factory-bean");
            }

            CountingServerFilter filter = serverCtx.getBean(CountingServerFilter.class);
            assertThat(filter.invocations.get()).isGreaterThanOrEqualTo(6);
        }
    }

    @Test
    void testServerConfLoadingViaConfigProperty() throws Exception {
        Path confFile = Files.createTempFile("tars-spring-boot4-", ".conf");
        try {
            String conf = "<tars>\n"
                    + "  <application>\n"
                    + "    <server>\n"
                    + "      app=ConfBootApp\n"
                    + "      server=ConfBootServer\n"
                    + "      localip=127.0.0.1\n"
                    + "      local=tcp -h 127.0.0.1 -p 0 -t 3000\n"
                    + "      <ConfBootApp.ConfBootServer.HelloObjAdapter>\n"
                    + "        endpoint=tcp -h 127.0.0.1 -p 0 -t 5000\n"
                    + "        servant=ConfBootApp.ConfBootServer.HelloObj\n"
                    + "        protocol=tars\n"
                    + "        threads=2\n"
                    + "      </ConfBootApp.ConfBootServer.HelloObjAdapter>\n"
                    + "    </server>\n"
                    + "    <client>\n"
                    + "      sync-invoke-timeout=3000\n"
                    + "      async-invoke-timeout=3000\n"
                    + "    </client>\n"
                    + "  </application>\n"
                    + "</tars>\n";
            Files.writeString(confFile, conf, StandardCharsets.UTF_8);

            try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(ServerTestConfig.class)
                    .web(WebApplicationType.NONE)
                    .properties(
                            "tars.keep-alive=false",
                            "config=" + confFile.toAbsolutePath())
                    .run()) {

                TarsSpringServerLifecycle lifecycle = ctx.getBean(TarsSpringServerLifecycle.class);
                assertThat(lifecycle.isRunning()).isTrue();
                int port = lifecycle.getBoundPort("ConfBootApp.ConfBootServer.HelloObj");
                assertThat(port).isGreaterThan(0);

                Communicator comm = ctx.getBean(Communicator.class);
                TestHelloPrx prx = TarsClientSupport.createClient(
                        comm,
                        TestHelloPrx.PROXY,
                        "ConfBootApp.ConfBootServer.HelloObj@tcp -h 127.0.0.1 -p " + port + " -t 5000");
                try {
                    assertThat(prx.hello(99, "conf")).isEqualTo("spring4-hello:99:conf");
                } finally {
                    ((ServantProxy) prx).destroy();
                }
            }
        } finally {
            Files.deleteIfExists(confFile);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void testSpringAotGenerationCompilesAndRunsWithZeroReflection() throws Exception {
        AnnotationConfigApplicationContext sourceContext = new AnnotationConfigApplicationContext();
        sourceContext.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                "tars.app", "AotApp",
                "tars.server", "AotServer",
                "tars.host", "127.0.0.1",
                "tars.port", "0",
                "tars.keep-alive", "false",
                "test.hello.endpoint", "AotApp.AotServer.HelloObj@tcp -h 127.0.0.1 -p 18080 -t 5000")));
        sourceContext.register(CombinedAotConfig.class);

        InMemoryGeneratedFiles generatedFiles = new InMemoryGeneratedFiles();
        DefaultGenerationContext generationContext = new DefaultGenerationContext(
                new NameGenerator(ClassName.get(CombinedAotConfig.class)),
                generatedFiles);

        ApplicationContextAotGenerator aotGenerator = new ApplicationContextAotGenerator();
        ClassName initializerClassName = aotGenerator.processAheadOfTime(sourceContext, generationContext);
        generationContext.writeGeneratedContent();

        Map<String, String> javaSources = new LinkedHashMap<>();
        generatedFiles.getGeneratedFiles(GeneratedFiles.Kind.SOURCE).forEach((path, source) -> {
            try {
                javaSources.put(path, new String(source.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        });

        assertThat(javaSources).isNotEmpty();

        // 1. Verify TarsServantAotProcessor emitted zero-reflection catalog registration
        String initializerSource = javaSources.get(initializerClassName.canonicalName().replace('.', '/') + ".java");
        assertThat(initializerSource).isNotNull();
        assertThat(initializerSource)
                .contains("registerTarsServantCatalog")
                .contains("TarsServantCatalog")
                .contains("\"HelloObj\"")
                .contains("\"HttpObj\"");

        // 2. Verify TarsClientInjectionPostProcessor emitted direct XxxPrx.PROXY code without reflection
        String pkgClientSource = javaSources.entrySet().stream()
                .filter(e -> e.getKey().contains("PackageFieldClientBean__TarsClient"))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing PackageFieldClientBean__TarsClient in " + javaSources.keySet()));
        assertThat(pkgClientSource)
                .contains("TestHelloPrx.PROXY")
                .contains("TarsClientSupport.createClient")
                .contains("instance.helloPrx =")
                .doesNotContain("setFieldReflectively");

        String setterClientSource = javaSources.entrySet().stream()
                .filter(e -> e.getKey().contains("SetterMethodClientBean__TarsClient"))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing SetterMethodClientBean__TarsClient"));
        assertThat(setterClientSource)
                .contains("TestHelloPrx.PROXY")
                .contains("instance.bindHelloPrx(")
                .doesNotContain("invokeMethodReflectively");

        String privSetterClientSource = javaSources.entrySet().stream()
                .filter(e -> e.getKey().contains("PrivateFieldWithSetterClientBean__TarsClient"))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing PrivateFieldWithSetterClientBean__TarsClient"));
        assertThat(privSetterClientSource)
                .contains("TestHelloPrx.PROXY")
                .contains("instance.setHelloPrx(")
                .doesNotContain("setFieldReflectively");

        // 3. Verify ZERO reflection member/method/field hints for business Servant / Prx / Proxy types
        RuntimeHints hints = generationContext.getRuntimeHints();
        var servantHint = hints.reflection().getTypeHint(TypeReference.of(TestHelloServant.class));
        if (servantHint != null) {
            assertThat(servantHint.methods()).isEmpty();
            assertThat(servantHint.fields()).isEmpty();
            assertThat(servantHint.constructors()).isEmpty();
            assertThat(servantHint.getMemberCategories()).isEmpty();
        }
        assertThat(hints.reflection().getTypeHint(TypeReference.of(TestHelloPrx.class))).isNull();
        assertThat(hints.reflection().getTypeHint(TypeReference.of(TestHelloPrx.TestHelloPrxProxy.class))).isNull();
        assertThat(hints.proxies().jdkProxyHints()).isEmpty();

        // 4. Compile ALL generated AOT Java sources with javac and execute the generated initializer!
        Path tempDir = Files.createTempDirectory("tars-spring-aot-compile-");
        try {
            List<Path> sourcePaths = new ArrayList<>();
            for (Map.Entry<String, String> entry : javaSources.entrySet()) {
                Path filePath = tempDir.resolve(entry.getKey());
                Files.createDirectories(filePath.getParent());
                Files.writeString(filePath, entry.getValue(), StandardCharsets.UTF_8);
                sourcePaths.add(filePath);
            }

            JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
            assertThat(compiler).isNotNull();
            DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
            try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
                Iterable<? extends JavaFileObject> units = fileManager.getJavaFileObjectsFromPaths(sourcePaths);
                List<String> options = List.of(
                        "-d", tempDir.toString(),
                        "-cp", System.getProperty("java.class.path"));
                Boolean compiled = compiler.getTask(null, fileManager, diagnostics, options, null, units).call();
                List<Diagnostic<? extends JavaFileObject>> errors = diagnostics.getDiagnostics().stream()
                        .filter(d -> d.getKind() == Diagnostic.Kind.ERROR)
                        .toList();
                assertThat(compiled)
                        .withFailMessage("AOT generated sources failed to compile: %s", errors)
                        .isTrue();
            }

            // 5. Execute the compiled AOT TarsServantCatalog initializer + generated *__TarsClient classes and invoke live RPC!
            try (URLClassLoader aotLoader = new URLClassLoader(
                    new URL[]{tempDir.toUri().toURL()},
                    getClass().getClassLoader())) {
                try (ConfigurableApplicationContext liveServer = new SpringApplicationBuilder(ServerTestConfig.class)
                        .web(WebApplicationType.NONE)
                        .properties(
                                "tars.app=AotTarget",
                                "tars.server=AotTargetServer",
                                "tars.host=127.0.0.1",
                                "tars.port=0",
                                "tars.keep-alive=false")
                        .run()) {
                    int livePort = liveServer.getBean(TarsSpringServerLifecycle.class).getBoundPort();
                    String liveEndpoint = "AotTarget.AotTargetServer.HelloObj@tcp -h 127.0.0.1 -p " + livePort + " -t 5000";

                    try (GenericApplicationContext aotContext = new GenericApplicationContext()) {
                        aotContext.getEnvironment().getPropertySources().addFirst(new MapPropertySource("aot-runtime", Map.of(
                                "test.hello.endpoint", liveEndpoint)));
                        aotContext.getBeanFactory().registerSingleton("tarsCommunicator", liveServer.getBean(Communicator.class));
                        aotContext.registerBean("pkgBean", PackageFieldClientBean.class);
                        aotContext.registerBean("setterBean", SetterMethodClientBean.class);
                        aotContext.registerBean("privBean", PrivateFieldWithSetterClientBean.class);

                        // Invoke generated registerTarsServantCatalog(DefaultListableBeanFactory)
                        Class<?> initClass = aotLoader.loadClass(initializerClassName.canonicalName());
                        var registerCatalogMethod = initClass.getDeclaredMethod(
                                "registerTarsServantCatalog",
                                org.springframework.beans.factory.support.DefaultListableBeanFactory.class);
                        registerCatalogMethod.setAccessible(true);
                        registerCatalogMethod.invoke(null, aotContext.getDefaultListableBeanFactory());

                        aotContext.refresh();

                        TarsServantCatalog catalog = aotContext.getBean(TarsServantCatalog.class);
                        assertThat(catalog.servants()).hasSize(1);
                        assertThat(catalog.servants().get(0).servantName()).isEqualTo("HelloObj");
                        assertThat(catalog.httpServices()).hasSize(1);
                        assertThat(catalog.httpServices().get(0).serviceName()).isEqualTo("HttpObj");

                        // Execute compiled *__TarsClient.apply(RegisteredBean, instance) methods directly!
                        Class<?> pkgAot = aotLoader.loadClass(
                                javaSources.keySet().stream()
                                        .filter(k -> k.contains("PackageFieldClientBean__TarsClient"))
                                        .findFirst().orElseThrow()
                                        .replace('/', '.').replace(".java", ""));
                        PackageFieldClientBean pkgClient = new PackageFieldClientBean();
                        pkgAot.getMethod("apply", org.springframework.beans.factory.support.RegisteredBean.class, PackageFieldClientBean.class)
                                .invoke(null, org.springframework.beans.factory.support.RegisteredBean.of(aotContext.getDefaultListableBeanFactory(), "pkgBean"), pkgClient);

                        Class<?> setterAot = aotLoader.loadClass(
                                javaSources.keySet().stream()
                                        .filter(k -> k.contains("SetterMethodClientBean__TarsClient"))
                                        .findFirst().orElseThrow()
                                        .replace('/', '.').replace(".java", ""));
                        SetterMethodClientBean setterClient = new SetterMethodClientBean();
                        setterAot.getMethod("apply", org.springframework.beans.factory.support.RegisteredBean.class, SetterMethodClientBean.class)
                                .invoke(null, org.springframework.beans.factory.support.RegisteredBean.of(aotContext.getDefaultListableBeanFactory(), "setterBean"), setterClient);

                        Class<?> privAot = aotLoader.loadClass(
                                javaSources.keySet().stream()
                                        .filter(k -> k.contains("PrivateFieldWithSetterClientBean__TarsClient"))
                                        .findFirst().orElseThrow()
                                        .replace('/', '.').replace(".java", ""));
                        PrivateFieldWithSetterClientBean privClient = new PrivateFieldWithSetterClientBean();
                        privAot.getMethod("apply", org.springframework.beans.factory.support.RegisteredBean.class, PrivateFieldWithSetterClientBean.class)
                                .invoke(null, org.springframework.beans.factory.support.RegisteredBean.of(aotContext.getDefaultListableBeanFactory(), "privBean"), privClient);

                        assertThat(pkgClient.helloPrx.hello(7, "aot-pkg")).isEqualTo("spring4-hello:7:aot-pkg");
                        assertThat(setterClient.getPrx().hello(8, "aot-setter")).isEqualTo("spring4-hello:8:aot-setter");
                        assertThat(privClient.getHelloPrx().hello(9, "aot-priv")).isEqualTo("spring4-hello:9:aot-priv");
                    }
                }
            }
        } finally {
            try (var stream = Files.walk(tempDir)) {
                stream.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException ignored) {
                    }
                });
            }
        }
    }

    @Test
    void testRuntimeHintsRegistersOnlyMinimalResources() {
        RuntimeHints hints = new RuntimeHints();
        new TarsSpringRuntimeHints().registerHints(hints, getClass().getClassLoader());
        assertThat(hints.reflection().typeHints()).isEmpty();
        assertThat(hints.proxies().jdkProxyHints()).isEmpty();
        assertThat(hints.resources().resourcePatternHints()).isNotEmpty();
    }

    @Test
    void testTarsSpringApplicationEnvironmentAndCliPrecedence() {
        var env = TarsSpringApplication.createEnvironment(
                getClass().getClassLoader(),
                new String[]{"--tars.host=127.0.0.1", "--tars.port=19090", "--tars.keep-alive=false"});
        assertThat(env.getProperty("tars.host")).isEqualTo("127.0.0.1");
        assertThat(env.getProperty("tars.port")).isEqualTo("19090");
        assertThat(env.getProperty("tars.keep-alive")).isEqualTo("false");

        TarsProperties bound = org.springframework.boot.context.properties.bind.Binder.get(env)
                .bind("tars", TarsProperties.class)
                .get();
        assertThat(bound.host()).isEqualTo("127.0.0.1");
        assertThat(bound.port()).isEqualTo(19090);
        assertThat(bound.keepAlive()).isFalse();
    }
}
