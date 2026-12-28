# TarsJava — 零反射、原生支持 GraalVM Native Image 的 Tars RPC 框架

[![Latest release](https://img.shields.io/github/v/release/tarsCloud/TarsJava)](https://github.com/TarsCloud/TarsJava/releases/latest)

**TarsJava** 是 [Tars](https://tarscloud.org) 微服务 RPC 框架的 Java 语言实现。基于 **Java 21+**、**Gradle 8.14+**、**Netty 4.2**、**Spring Boot 4.2（Spring Framework 7.1 AOT）** 与 **GraalVM Native Image** 全面重构，通过 `.tars` IDL 编译期静态代码生成彻底消除运行时反射、JDK 动态代理与 `sun.misc.Unsafe`，实现媲美 C++/Go/Rust 的原生编译体验与高性能零拷贝通信。

| 资源 | 链接 |
|---|---|
| 官网 | [tarscloud.org](https://tarscloud.org) |
| English README | [README.md](./README.md) |
| IDL 编译器（`tarsc`） | [tarsc.lock](./tarsc.lock) |
| 4×4 跨语言互通测试 | [interop](./interop) |

---

## 核心特性

- **编译期零反射静态代码生成**。Gradle 调用锁定的本机 tarsc 直接从 `.tars` 生成以下代码。
  - 继承 `TarsStructBase` 的结构体（静态直调 `writeTo` / `readFrom` / `newInit()`）；
  - 服务端静态分发器 `XxxServantDispatcher`（`switch (funcName)` 零拷贝解码、静态直调业务实现）并通过 `XxxServant._tarsDispatcher()` 自动绑定；
  - 客户端静态代理 `XxxPrxProxy`（通过 `XxxPrx.PROXY` 创建），支持同步、`async_*`（强类型直调回调）、`promise_*`（`CompletableFuture`）——**彻底去除 `Proxy.newProxyInstance`、`MethodHandles.unreflect`、`AnalystManager` 与 `BeanAccessor`/`Unsafe`**。
- **开箱即用的 GraalVM Native Image 能力**：写完标准 Tars 服务（纯 Java 或 Spring Boot 4.2）即可本地一键编出单文件原生二进制，**无需手写任何 `reflect-config.json` 或 `proxy-config.json`**。
- **Spring Boot 4.2 / Spring Framework 7.1 原生 AOT 集成**：全面采用 `@AutoConfiguration`（`proxyBeanMethods = false`）、`AutoConfiguration.imports`、不可变 Java `record` `@ConfigurationProperties("tars")`、编译期 AOT Servant 目录（`TarsServantAotProcessor`）以及 `@TarsClient` 编译期静态注入（`BeanRegistrationAotProcessor` + `TarsClientFactoryBean`）。
- **统一 Transport、Netty 4.2 零拷贝与 DNS 寻址层**：直接在 Netty `ByteBuf` 上完成单缓冲零拷贝编解码（`com.qq.tars.transport` + `com.qq.tars.transport.netty`）；JVM 下自动启用 KQueue/Epoll 与异步 DNS，GraalVM Native Image 下自动切换零 JNI 的 NIO + `CachingDnsResolver`。
- **双向 Push Callback 推送机制**：完整支持客户端/服务端双向 Push 推送、保活心跳与断连重连回调（`PushCallback`、`PushHelper`、`PushServer`），与 TarsCpp / TarsGo / TarsRust 协议对齐。
- **纯 Gradle 8.14 构建体系**：全面移除 Maven，通过 `buildSrc` 约定插件 `id("tars-idl")` 与 `id("tars-native")` 统一串联 IDL 生成、Spring AOT 与 Native Image 编译。
- **4×4 跨语言互通验证**：内置 `interop/` 自动化测试矩阵，覆盖 **Java（JVM 与 Native 二进制）↔ C++ ↔ Go ↔ Rust** 全部 16 组双向调用。

---

## 环境要求

[通过 Gradle 接入统一 tarsc 并验证 Kotlin](docs/tarsc.md)

- **JDK 21+**（如需编译 GraalVM Native Image，请使用 **Oracle GraalVM JDK 21+** 或 **GraalVM JDK 25+**）
- **Gradle Wrapper**（仓库自带 `./gradlew`，版本 `8.14.9`）

---

## 目录结构

| 模块 / 目录 | 功能说明 |
|---|---|
| [`tars-codec`](tars-codec/README.md) | Java 8 字节码，Java、Kotlin、Android 共用的零第三方依赖编解码包。完整 RPC 工程保持原依赖，避免与 tars-common-api 重复引入 |
| [`tars-android`](tars-android/README.md) | Android 轻量 TCP RPC 客户端，支持单连接多请求并发复用。仅依赖 tars-codec，使用 tars2android --client 生成代理 |
| `tars-common-api` | Tars 二进制协议编解码（`TarsInputStream` / `TarsOutputStream` / `TarsStructBase`）、静态 RPC 契约（`TarsServantDispatcher`、`TarsProxyInvoker`、`TarsProxyDescriptor`、`AbstractTarsProxy`）、Push Callback 接口、统一 `Transport` 与 `DnsResolver` 抽象 |
| `tars-netty` | Netty 4.2 零拷贝传输层、`TarsEncoder`/`TarsDecoder`、`NettyDnsResolver`、传输层选择器与内置 GraalVM 运行时初始化配置 |
| `core`（`:tars-core`） | 客户端（`Communicator`、`ObjectProxy`、`TarsInvoker`、负载均衡）、服务端（`TarsNativeServer`、`Server`、`TarsServantProcessor`、`PushServer`），以及用新 `tarsc` 重生成的 9 套零反射系统协议（`AdminF`、`QueryF`、`ConfigF`、`LogF`、`NodeF`、`NotifyF`、`PropertyF`、`StatF`） |
| `tars-native` | GraalVM Native Image 运行态检测（`NativeDetector`） |
| `tars-plugins` | Logback 远程日志上报等扩展插件 |
| `tars-all` | 聚合依赖模块 |
| `spring/tars-spring-boot-starter` | Spring Boot 4.2 / Spring Framework 7.1 原生 AOT Starter（`@TarsServant`、`@TarsClient`、`@EnableTarsServer`、`TarsProperties`、`TarsSpringApplication` 与 AOT 处理器） |
| `spring/tars-spring-cloud-starter` | Spring Cloud 5.1 集成（Eureka 注册与服务发现） |
| `spring/tars-http-extension` | Spring WebMVC HTTP 拦截器与 Tars 监控上报 |
| `buildSrc` | Gradle 约定插件：`id("tars-idl")` 与 `id("tars-native")` |
| `tarsc.lock` | 编译器版本和各平台校验值 |
| `examples/` | 原生纯 Java 示例（`tars-native-server`、`tars-native-client`）、Spring Boot 4.2 原生示例（`tars-native-spring-server`）、quickstart、压测及 Spring Boot/Cloud 示例 |
| `interop/` | 4×4 跨语言互通测试套件（Java JVM/Native、C++、Go、Rust） |

---

## 快速上手一：纯 Java 零反射 Tars 服务 & GraalVM 原生编译

完整可运行示例见 [examples/tars-native-server](./examples/tars-native-server) 与 [examples/tars-native-client](./examples/tars-native-client)。

### 1. 定义 `.tars` 接口文件（`src/main/tars/native_demo.tars`）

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

### 2. 配置 `build.gradle.kts`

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
    mode.set("all") // 可选 "servant"、"client" 或 "all"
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

### 3. 编写业务实现并使用 `TarsNativeServer` 启动

编译时 `tars-idl` 插件会自动调用 `tarsc` 生成 `DemoServant`（自带默认 `_tarsDispatcher()`）、`DemoServantDispatcher`、`DemoPrx`（自带 `DemoPrx.PROXY`）、`DemoPrxProxy` 与 `DemoPrxCallback`。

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
        .config(args) // 可选：支持 --host、--port、--config=server.conf
        .servant("TestApp.NativeServer.DemoObj", new DemoServantImpl())
        .build()
        .start()) {
    server.awaitTermination();
}
```

### 4. 客户端调用（同步 / 异步回调 / Promise / Push Callback）

```java
Communicator communicator = CommunicatorFactory.getInstance().getCommunicator();
DemoPrx prx = communicator.stringToProxy(
        DemoPrx.PROXY,
        "TestApp.NativeServer.DemoObj@tcp -h localhost -p 18080");

// 1. 同步调用（含 out 出参 Holder）
Holder<Integer> sum = new Holder<>();
Holder<String> detail = new Holder<>();
int product = prx.computeWithOut(6, 7, sum, detail);

// 2. 异步回调（零反射，强类型直接分发）
prx.async_hello(new DemoPrxCallback() {
    @Override public void callback_hello(String ret) { System.out.println(ret); }
    @Override public void callback_computeWithOut(int ret, int s, String d) {}
    @Override public void callback_routedEcho(String ret) {}
    @Override public void callback_expired() {}
    @Override public void callback_exception(Throwable ex) { ex.printStackTrace(); }
}, 1, "Tars");

// 3. CompletableFuture Promise 调用
CompletableFuture<String> future = prx.promise_hello(2, "Native");

// 4. 双向 Push Callback 推送监听
((ServantProxy) prx).setPushCallback(new PushCallback() {
    @Override
    public void onPush(byte[] data) {
        System.out.println("收到服务端推送: " + new String(data));
    }
});
```

---

## 快速上手二：Spring Boot 4.2 原生 AOT Tars 服务

完整可运行示例见 [examples/tars-native-spring-server](./examples/tars-native-spring-server)。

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

本地开发无需编写传统 `server.conf`（同时也兼容 `--config=server.conf`）：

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

### 3. Servant Bean 与启动类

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

> **关于 GraalVM 21 与 GraalVM 25+ 的说明**：上游 Spring Boot 4.x 的 `SpringApplication.run(...)` 在 Native Image 模式下要求最低 Java 25。`TarsSpringApplication.run(...)` 在 JVM 与 GraalVM 25+ 上直接调用标准 `SpringApplication.run(...)`，在 GraalVM 21 Native Image 上则直接通过 Spring Framework 7.1 的 AOT `GenericApplicationContext` 启动 Spring Boot 4.2 生成的 AOT 初始化器，实现无缝兼容。

### 4. `@TarsClient` 零反射客户端注入

`@TarsClient` 支持字段、Setter 方法与构造器注入（`TarsClientFactoryBean<T>`）。在 Spring Boot `processAot` 阶段，`TarsClientInjectionPostProcessor`（`BeanRegistrationAotProcessor`）会生成直接引用 `XxxPrx.PROXY` 的静态装配代码，原生运行时零反射：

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

## 构建、测试与本地原生编译命令

### 运行全量单元与集成测试

```bash
./gradlew test --no-daemon
```

### 本地一键编译 GraalVM Native Image 原生可执行文件

通过 `GRAALVM_HOME` 或 `-PgraalvmHome=...` 指定本地 GraalVM JDK 21+ / 25+ 路径：

```bash
export GRAALVM_HOME=/path/to/graalvm-jdk-21/Contents/Home
export JAVA_HOME=$GRAALVM_HOME

# 编译纯 Java Tars 原生服务端与客户端（加 -PtarsNativeQuick=true 可开启 -Ob 快速开发编译）
./gradlew :examples:tars-native-server:nativeCompile :examples:tars-native-client:nativeCompile --no-daemon

# 编译 Spring Boot 4.2 AOT 原生 Tars 服务端
./gradlew :examples:tars-native-spring-server:nativeCompile --no-daemon
```

直接运行编译出的单文件原生可执行程序：

```bash
./examples/tars-native-server/build/native/nativeCompile/tars-native-server --host=127.0.0.1 --port=18080
./examples/tars-native-client/build/native/nativeCompile/tars-native-client --host=localhost --port=18080

./examples/tars-native-spring-server/build/native/nativeCompile/tars-native-spring-server --tars.host=127.0.0.1 --tars.port=18081
```

### 运行 4×4 跨语言互通测试

验证 Java ↔ C++ ↔ Go ↔ Rust 全部 16 组双向协议互通：

```bash
# JVM Java <-> C++ / Go / Rust（16 组）
./gradlew :interop:test --no-daemon

# Native 二进制 Java <-> C++ / Go / Rust（16 组）
./gradlew :interop:nativeCompile :interop:nativeClientCompile --no-daemon
TARS_JAVA_SERVER_BIN=$PWD/interop/build/native/nativeCompile/interop-java-server \
TARS_JAVA_CLIENT_BIN=$PWD/interop/build/native/nativeClientCompile/interop-java-client \
./gradlew :interop:test --rerun-tasks --no-daemon
```

---

## GraalVM Native Image 实测表现（Oracle GraalVM 21.0.12，Apple M1 Max）

在 **零手写反射/代理 JSON** 条件下，对 `tars-native-server` ↔ `tars-native-client`（4 线程 20,000 次调用）与 `tars-native-spring-server` 的实测数据如下：

| 测试项 / 指标 | GraalVM 21 原生二进制 | GraalVM 21 JVM (HotSpot) | 对比提升 |
|---|---:|---:|---:|
| 纯 Java 服务端冷启动（中位数） | **48.7 ms**（最低 38.2 ms） | 1,144.7 ms | **快 23.5×** |
| 纯 Java 服务端空闲内存（RSS） | **29.95 MB** | 148.52 MB | **低 5.0×** |
| 2 万次短跑吞吐（4 线程） | **17,792 QPS**（均延 56.2 µs） | 9,700 QPS（均延 103.1 µs） | **高 1.83×** |
| Spring Boot 4.2 原生服务端冷启动 | **34.2 ms**（最低 31.7 ms） | — | 业务类 0 反射 Hint |
| Spring Boot 4.2 原生服务端空闲 RSS | **47.28 MB** | — | 无 Tomcat 纯 RPC 运行态 |
| 纯 Java 原生二进制体积 | **63.4 MB**（`tars-native-server`） | — | 单文件独立可执行 |
| Spring Boot 4.2 原生二进制体积 | **92.9 MB**（`tars-native-spring-server`） | — | 单文件独立可执行 |

---

## TarsFramework 控制面部署

如需使用 Docker 部署完整 Tars 控制面（`TarsFramework` + `TarsWeb` + `tars-node`），请参考官方文档：[tarscloud.org](https://tarscloud.org)。

## 开源协议

TarsJava 基于 [BSD 3-Clause License](./LICENSE.TXT) 协议开源。


### 安装 IDL 编译器

构建或生成代码时默认按需安装锁定版本的编译器。设置环境变量 `TARSC_AUTO_INSTALL=0` 可仅使用已安装的工具。手动安装可执行 `sh scripts/install-tarsc.sh`，Windows PowerShell 执行 `.\scripts\install-tarsc.ps1`。脚本按 `tarsc.lock` 校验并安装当前主机的编译器。各项目共享 `~/.tars/versions` 或 `TARSC_CACHE_DIR`。离线时追加 `--assets 目录`（PowerShell 用 `-Assets 目录`），提供同批 ZIP。

将环境变量 `TARSC_ASSETS_DIR` 设为宿主机 ZIP 所在目录的绝对路径。CNB 原文件名和锁文件中的名称均可使用。缺包时默认尝试下载，设置 `TARSC_OFFLINE=1` 可禁止联网。校验失败会停止安装。

## TARS v1 Push Callback

Java、Kotlin 和 Android 共用 `PushCallback.typed`。以生成的 PushNotice 为例，Java 可以注册 `PushCallback.typed(PushNotice::new, this::onNotice)`，Kotlin 可以注册 `PushCallback.typed({ PushNotice() }, { onNotice(it) })`。服务端通过 PushHelper 发送 notice.toByteArray()。Android 的连接与回调生命周期见 [tars-android](tars-android/README.md)。
