# TarsJava — Zero-Reflection, GraalVM Native-Ready Tars RPC Framework

[![Latest release](https://img.shields.io/github/v/release/tarsCloud/TarsJava)](https://github.com/TarsCloud/TarsJava/releases/latest)

**TarsJava** is the high-performance Java implementation of the [Tars](https://tarscloud.org) microservice RPC framework. Built for **Java 21+**, **Gradle 8.14+**, **Netty 4.2**, **Spring Boot 4.2 (Spring Framework 7.1 AOT)**, and **GraalVM Native Image**, TarsJava eliminates runtime reflection, JDK dynamic proxies, and `sun.misc.Unsafe` hacks by generating static, zero-copy codecs, dispatchers, and client proxies directly from `.tars` IDL files.

| Resource | Link |
|---|---|
| Homepage | [tarscloud.org](https://tarscloud.org) |
| 中文文档 | [README.zh.md](./README.zh.md) |
| IDL Compiler (`tarsc`) | [tarsc.lock](./tarsc.lock) |
| 4×4 Cross-Language Interop | [interop](./interop) |

---

## Key Features

- **Zero-reflection static code generation** uses the locked host tarsc to generate the following code.
  - `TarsStructBase` structs with direct `writeTo` / `readFrom` / `newInit()` codecs;
  - Server-side `XxxServantDispatcher` (`switch (funcName)`) wired automatically via `XxxServant._tarsDispatcher()`;
  - Client-side `XxxPrxProxy` (`XxxPrx.PROXY`) for sync, `async_*` (typed direct callback invocation), and `promise_*` (`CompletableFuture`) calls — **no `Proxy.newProxyInstance`, no `MethodHandles.unreflect`, no `AnalystManager`, no `BeanAccessor`/`Unsafe`**.
- **First-Class GraalVM Native Image Support**: Compile standard Tars services and Spring Boot 4.2 AOT services directly to standalone native executables with **zero hand-written `reflect-config.json` or `proxy-config.json`**.
- **Spring Boot 4.2 / Spring Framework 7.1 Native AOT**: Modern `@AutoConfiguration` (`proxyBeanMethods = false`), `AutoConfiguration.imports`, immutable Java `record` `@ConfigurationProperties("tars")`, compile-time AOT servant catalog (`TarsServantAotProcessor`), and compile-time `@TarsClient` injection (`BeanRegistrationAotProcessor` + `TarsClientFactoryBean`).
- **Unified Transport, Zero-Copy Netty 4.2 & DNS Layer**: Single-buffer zero-copy encoding/decoding directly on Netty `ByteBuf` slices, pluggable transport & DNS resolution (`com.qq.tars.transport` + `com.qq.tars.transport.netty`), KQueue/Epoll on JVM, and zero-JNI NIO + `CachingDnsResolver` defaults in GraalVM Native Image.
- **Bidirectional Push Callback**: Full client/server push callback mechanism (`PushCallback`, `PushHelper`, `PushServer`, keep-alive & reconnect notifications) aligned with TarsCpp, TarsGo, and TarsRust.
- **Gradle-Only Build & Convention Plugins**: Pure Gradle 8.14.9 with `buildSrc` plugins `id("tars-idl")` and `id("tars-native")` (Maven removed).
- **4×4 Cross-Language Interoperability**: Automated wire-protocol test matrix verifying **Java (JVM & Native Image) ↔ C++ ↔ Go ↔ Rust** in all 16 combinations.

---

## Requirements

[Using a shared tarsc with Gradle and Kotlin](docs-en/tarsc.md)

- **JDK 21+** (for GraalVM Native Image builds: **Oracle GraalVM JDK 21+** or **GraalVM JDK 25+**)
- **Gradle Wrapper** (`./gradlew`, bundles Gradle `8.14.9`)

---

## Repository Structure

| Module / Directory | Description |
|---|---|
| [`tars-codec`](tars-codec/README.md) | Standalone Java 8 codec for Java, Kotlin and Android, with no third-party runtime dependencies. RPC applications should keep tars-common-api and omit this separate JAR |
| [`tars-android`](tars-android/README.md) | Lightweight Android RPC client with concurrent calls over one TCP connection. Depends only on tars-codec. Use tars2android --client to generate proxies |
| `tars-common-api` | Protocol codec (`TarsInputStream` / `TarsOutputStream` / `TarsStructBase`), static RPC contracts (`TarsServantDispatcher`, `TarsProxyInvoker`, `TarsProxyDescriptor`, `AbstractTarsProxy`), Push Callback API, unified `Transport` & `DnsResolver` interfaces |
| `tars-netty` | Netty 4.2 zero-copy transport, `TarsEncoder`/`TarsDecoder`, `NettyDnsResolver`, native transport selector, and built-in GraalVM runtime-init metadata |
| `core` (`:tars-core`) | Client (`Communicator`, `ObjectProxy`, `TarsInvoker`, load balancing), Server (`TarsNativeServer`, `Server`, `TarsServantProcessor`, `PushServer`), and regenerated zero-reflection system protocols (`AdminF`, `QueryF`, `ConfigF`, `LogF`, `NodeF`, `NotifyF`, `PropertyF`, `StatF`) |
| `tars-native` | GraalVM Native Image runtime detection (`NativeDetector`) |
| `tars-plugins` | Logback server appender and extensions |
| `tars-all` | Aggregation module |
| `spring/tars-spring-boot-starter` | Spring Boot 4.2 / Spring Framework 7.1 Native AOT starter (`@TarsServant`, `@TarsClient`, `@EnableTarsServer`, `TarsProperties`, `TarsSpringApplication`, AOT processors) |
| `spring/tars-spring-cloud-starter` | Spring Cloud 5.1 integration (Eureka service registration & discovery) |
| `spring/tars-http-extension` | Spring WebMVC HTTP interceptor & Tars stat reporting |
| `buildSrc` | Gradle convention plugins: `id("tars-idl")` and `id("tars-native")` |
| `tarsc.lock` | Compiler version and checksums for seven platforms |
| `examples/` | Standalone native examples (`tars-native-server`, `tars-native-client`), Spring Boot 4.2 native example (`tars-native-spring-server`), quickstart, stress, and Spring Boot/Cloud examples |
| `interop/` | 4×4 cross-language interoperability suite (Java JVM/Native, C++, Go, Rust) |

---

## Quick Start 1: Standalone Zero-Reflection Tars Service & GraalVM Native Image

See complete runnable projects in [examples/tars-native-server](./examples/tars-native-server) and [examples/tars-native-client](./examples/tars-native-client).

### 1. Define a `.tars` IDL (`src/main/tars/native_demo.tars`)

```tars
module NativeDemo
{
    struct DemoRequest
    {
        0 require int id;
        1 require string name;
        2 optional vector<byte> payload;
    };

    interface Demo
    {
        string hello(int no, string name);
        int computeWithOut(int a, int b, out int sum, out string detail);
        string routedEcho(routekey string key, string message);
    };
};
```

### 2. Configure `build.gradle.kts`

```kotlin
plugins {
    java
    application
    id("tars-idl")
    id("tars-native")
}

tarsIdl {
    idlDir.set(layout.projectDirectory.dir("src/main/tars"))
    packagePrefix.set("com.qq.tars.example.")
    mode.set("all") // "servant", "client", or "all"
}

application {
    mainClass.set("com.qq.tars.example.native_server.NativeServerMain")
}

dependencies {
    implementation(project(":tars-core"))
    implementation(project(":tars-netty"))
}

graalvmNative {
    binaries {
        named("main") {
            imageName.set("tars-native-server")
        }
    }
}
```

### 3. Implement the Servant & Start with `TarsNativeServer`

`tarsc` generates `DemoServant` (with default `_tarsDispatcher()`), `DemoServantDispatcher`, `DemoPrx` (with `DemoPrx.PROXY`), `DemoPrxProxy`, and `DemoPrxCallback` automatically during compilation.

```java
public class DemoServantImpl implements DemoServant {
    @Override
    public String hello(int no, String name) {
        return "hello no=" + no + ", name=" + name;
    }

    @Override
    public int computeWithOut(int a, int b, Holder<Integer> sum, Holder<String> detail) {
        sum.value = a + b;
        detail.value = a + "+" + b + "=" + sum.value;
        return a * b;
    }

    @Override
    public String routedEcho(String key, String message) {
        return key + ":" + message;
    }
}
```

```java
try (TarsNativeServer server = TarsNativeServer.builder()
        .app("TestApp")
        .server("NativeServer")
        .bind("0.0.0.0", 18080)
        .config(args) // optional: supports --host, --port, --config=server.conf
        .servant("TestApp.NativeServer.DemoObj", new DemoServantImpl())
        .build()
        .start()) {
    server.awaitTermination();
}
```

### 4. Invoke from Client (Sync / Async / Promise / Push Callback)

```java
Communicator communicator = CommunicatorFactory.getInstance().getCommunicator();
DemoPrx prx = communicator.stringToProxy(
        DemoPrx.PROXY,
        "TestApp.NativeServer.DemoObj@tcp -h localhost -p 18080");

// 1. Sync call with out Holders
Holder<Integer> sum = new Holder<>();
Holder<String> detail = new Holder<>();
int product = prx.computeWithOut(6, 7, sum, detail);

// 2. Async callback (zero-reflection typed callback invocation)
prx.async_hello(new DemoPrxCallback() {
    @Override public void callback_hello(String ret) { System.out.println(ret); }
    @Override public void callback_computeWithOut(int ret, int s, String d) {}
    @Override public void callback_routedEcho(String ret) {}
    @Override public void callback_expired() {}
    @Override public void callback_exception(Throwable ex) { ex.printStackTrace(); }
}, 1, "Tars");

// 3. CompletableFuture promise call
CompletableFuture<String> future = prx.promise_hello(2, "Native");

// 4. Bidirectional Push Callback
((ServantProxy) prx).setPushCallback(new PushCallback() {
    @Override
    public void onPush(byte[] data) {
        System.out.println("Received push: " + new String(data));
    }
});
```

---

## Quick Start 2: Spring Boot 4.2 Native AOT Tars Service

See the full runnable example in [examples/tars-native-spring-server](./examples/tars-native-spring-server).

### 1. `build.gradle.kts`

```kotlin
plugins {
    java
    id("org.springframework.boot")
    id("tars-idl")
    id("tars-native")
}

tarsIdl {
    idlDir.set(layout.projectDirectory.dir("src/main/tars"))
    packagePrefix.set("com.qq.tars.example.spring.")
    mode.set("all")
}

dependencies {
    implementation(project(":spring:tars-spring-boot-starter"))
}

springBoot {
    mainClass.set("com.qq.tars.example.spring.NativeSpringServerApplication")
}
```

### 2. `src/main/resources/application.yml`

No legacy `server.conf` is required for local development (passing `--config=server.conf` is still supported):

```yaml
spring:
  main:
    web-application-type: none

tars:
  app: TestApp
  server: NativeSpringServer
  host: 0.0.0.0
  port: ${TARS_PORT:18080}
  threads: 4
  keep-alive: true
```

### 3. Servant Bean & Application Entry Point

```java
@TarsServant("HelloObj")
public class HelloServantImpl implements HelloServant {
    private final GreetingService greetingService;

    public HelloServantImpl(GreetingService greetingService) {
        this.greetingService = greetingService;
    }

    @Override
    public String hello(int no, String name) {
        return greetingService.formatHello(no, name);
    }
}
```

```java
@SpringBootApplication(proxyBeanMethods = false)
public class NativeSpringServerApplication {
    public static void main(String[] args) {
        TarsSpringApplication.run(NativeSpringServerApplication.class, args);
    }
}
```

> **Note on GraalVM 21 vs GraalVM 25+ for Spring Boot 4.2**: Upstream Spring Boot 4.x's `SpringApplication.run(...)` enforces a minimum of Java 25 inside Native Images. `TarsSpringApplication.run(...)` delegates directly to standard `SpringApplication.run(...)` on JVM and GraalVM 25+, and automatically boots Spring Framework 7.1's AOT `GenericApplicationContext` initializer when running natively on GraalVM 21.

### 4. `@TarsClient` Zero-Reflection Injection

`@TarsClient` supports field, method, and constructor injection (`TarsClientFactoryBean<T>`). During Spring Boot `processAot`, `TarsClientInjectionPostProcessor` (`BeanRegistrationAotProcessor`) emits direct static wiring referencing `XxxPrx.PROXY` with zero runtime field reflection:

```java
@Component
public class OrderFacade {
    private HelloPrx helloPrx;

    @TarsClient("TestApp.NativeSpringServer.HelloObj@tcp -h 127.0.0.1 -p 18080")
    public void setHelloPrx(HelloPrx helloPrx) {
        this.helloPrx = helloPrx;
    }
}
```

---

## Building, Testing & Native Compilation

### Run All Unit & Integration Tests

```bash
./gradlew test --no-daemon
```

### Compile Standalone GraalVM Native Image Executables

Point `GRAALVM_HOME` (or `-PgraalvmHome=...`) to your local GraalVM JDK 21+ / 25+ installation:

```bash
export GRAALVM_HOME=/path/to/graalvm-jdk-21/Contents/Home
export JAVA_HOME=$GRAALVM_HOME

# Pure Java Tars native server & client (add -PtarsNativeQuick=true for faster -Ob dev builds)
./gradlew :examples:tars-native-server:nativeCompile :examples:tars-native-client:nativeCompile --no-daemon

# Spring Boot 4.2 AOT native Tars server
./gradlew :examples:tars-native-spring-server:nativeCompile --no-daemon
```

Run the compiled executables directly:

```bash
./examples/tars-native-server/build/native/nativeCompile/tars-native-server --host=127.0.0.1 --port=18080
./examples/tars-native-client/build/native/nativeCompile/tars-native-client --host=localhost --port=18080

./examples/tars-native-spring-server/build/native/nativeCompile/tars-native-spring-server --tars.host=127.0.0.1 --tars.port=18081
```

### 4×4 Cross-Language Interoperability Tests

Verify Java ↔ C++ ↔ Go ↔ Rust wire compatibility:

```bash
# JVM Java <-> C++ / Go / Rust (16 combinations)
./gradlew :interop:test --no-daemon

# Native Java <-> C++ / Go / Rust (16 combinations)
./gradlew :interop:nativeCompile :interop:nativeClientCompile --no-daemon
TARS_JAVA_SERVER_BIN=$PWD/interop/build/native/nativeCompile/interop-java-server \
TARS_JAVA_CLIENT_BIN=$PWD/interop/build/native/nativeClientCompile/interop-java-client \
./gradlew :interop:test --rerun-tasks --no-daemon
```

---

## Native Image Benchmarks (Oracle GraalVM 21.0.12, Apple M1 Max)

Measured with **zero hand-written reflection/proxy JSON** across `tars-native-server` ↔ `tars-native-client` (20,000 RPCs, 4 threads) and `tars-native-spring-server`:

| Workload / Metric | GraalVM 21 Native Binary | GraalVM 21 JVM (HotSpot) | Improvement |
|---|---:|---:|---:|
| Standalone Server Cold Start (median) | **48.7 ms** (min 38.2 ms) | 1,144.7 ms | **23.5× faster** |
| Standalone Server Idle RSS | **29.95 MB** | 148.52 MB | **5.0× lower** |
| Standalone 20k-RPC Throughput (4T) | **17,792 QPS** (56.2 µs avg) | 9,700 QPS (103.1 µs avg) | **1.83× higher** |
| Spring Boot 4.2 Native Cold Start | **34.2 ms** (min 31.7 ms) | — | Zero reflection hints |
| Spring Boot 4.2 Native Idle RSS | **47.28 MB** | — | Tomcat-free RPC server |
| Standalone Native Binary Size | **63.4 MB** (`tars-native-server`) | — | Single self-contained binary |
| Spring Boot 4.2 Native Binary Size | **92.9 MB** (`tars-native-spring-server`) | — | Single self-contained binary |

---

## TarsFramework Deployment (Docker)

To deploy a full Tars control plane (`TarsFramework` + `TarsWeb` + `tars-node`) locally with Docker, refer to the official [TarsFramework Docker guide](https://tarscloud.org).

## License

TarsJava is licensed under the [BSD 3-Clause License](./LICENSE.TXT).


### Install the IDL compiler

The build or generator installs the locked host compiler on demand. Set `TARSC_AUTO_INSTALL=0` to require an existing copy. To install manually, run `sh scripts/install-tarsc.sh` or `.\scripts\install-tarsc.ps1` in Windows PowerShell. The installer verifies the host tool against `tarsc.lock` and shares it through `~/.tars/versions` or `TARSC_CACHE_DIR`. For offline use, pass `--assets DIRECTORY` (PowerShell `-Assets DIRECTORY`) with the matching ZIP.

Set `TARSC_ASSETS_DIR` to the absolute directory containing the host ZIP. Both the CNB and lockfile names work. If the ZIP is missing, the installer can download it unless `TARSC_OFFLINE=1`. A checksum failure stops installation.

## TARS v1 Push Callback

Java, Kotlin and Android share `PushCallback.typed`. Register `PushCallback.typed(PushNotice::new, this::onNotice)` with setPushCallback and send the generated notice.toByteArray() with PushHelper. See [tars-android](tars-android/README.md) for queue and connection lifecycle details.
