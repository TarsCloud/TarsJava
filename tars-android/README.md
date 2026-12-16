# tars-android 轻量 RPC 客户端

适合 Java、Kotlin 和 Android 应用通过 TCP 直连 TARS v1 服务。运行时只依赖 [tars-codec](../tars-codec/README.md)。客户端和 TarsJava 服务端共用 TarsPacketHeader、TarsBodyWriter、TarsBodyReader、Holder 及字段编解码逻辑。客户端与 TarsJava 的 TicketFeature 共用 PendingRequests，按请求编号匹配响应并按连接清理请求。Android 端使用标准 Socket，不引入 Netty、Spring 或服务端框架。

## 安装

使用 JDK 21 在 TarsJava 根目录构建。两个 JAR 均使用 Java 8 字节码。

```bash
./gradlew :tars-codec:publishToMavenLocal :tars-android:publishToMavenLocal
```

在消费工程的依赖仓库中启用 `mavenLocal()`，并添加以下依赖。客户端会自动引入相同版本的 tars-codec。

```kotlin
dependencies {
    implementation("com.tencent.tars:tars-android:2.0.0")
}
```

执行 `./gradlew :tars-android:offlineZip` 会在 `tars-android/build/distributions` 生成含两个 JAR、说明和示例 IDL 的 ZIP。离线工程可以直接复制两个 JAR 到应用模块的 libs 目录，再使用 `implementation(files("libs/tars-android-2.0.0.jar", "libs/tars-codec-2.0.0.jar"))`。避免同时引入 tars-common-api、完整 TarsJava RPC SDK 或旧 Android TUP 库，防止重复类。

Android 应用需要在 AndroidManifest.xml 的 manifest 节点中声明网络权限。

```xml
<uses-permission android:name="android.permission.INTERNET" />
```

## 生成客户端

以 [hello.tars](../interop/kotlin/hello.tars) 为例，以下两个入口等价。使用包含 client 选项的新版 tarsc，将输出目录加入 Java 源码目录。

```bash
tarsc --android_out=client:gen interop/kotlin/hello.tars
# 或
tars2android --client --dir=gen interop/kotlin/hello.tars
```

默认不加 client 时只生成数据类和编解码。客户端模式额外为每个 interface 生成一个 `接口名Prx`，不生成服务端。默认保留 prx 和 IDL 模块名大小写。旧 Agent 或回调接口的使用者需要迁移调用代码。客户端模式与自定义第三方 extends-package 不兼容。

## 调用

以下 Java 示例在后台线程执行。应用内建议按服务复用客户端，由生命周期所有者在退出时关闭。示例中的 10.0.2.2 是 Android 模拟器访问宿主机的地址，端口和对象名需与实际服务一致。

```java
import com.qq.tars.android.TarsClient;
import prx.TestApp.HelloPrx;
import java.util.concurrent.Future;

try (TarsClient client = new TarsClient("10.0.2.2", 18084,
        "TestApp.HelloServer.HelloObj", 3000, 64)) {
    HelloPrx hello = new HelloPrx(client);
    String result = hello.hello(1, "你好");
    Future<String> first = hello.async_hello(2, "Android");
    Future<String> second = hello.async_hello(3, "Kotlin");
    String b = second.get();
    String a = first.get();
}
```

Kotlin 可以直接使用生成的 Java 类。例如在已配置协程的应用中使用以下代码。

```kotlin
val text = withContext(Dispatchers.IO) {
    HelloPrx(client).hello(1, "你好")
}
```

- 同步方法和 Future.get 会阻塞调用线程，不能在 Android 主线程等待。异步方法以 async_ 开头，返回 Future。客户端不会切换到 UI 线程。
- out 参数使用 `com.qq.tars.common.support.Holder<T>`。异步调用完成后再读取 value，调用期间不要修改参数、复用 Holder 或共享可变容器。同步和异步方法都支持在末尾追加 `Map<String,String>` 作为 context。
- 无返回值且没有 out 参数的方法另有 oneway_ 入口。其 Future 完成表示写入成功，服务端不会返回确认。普通 void 调用仍等待响应。
- 可调用 client.ping()。应用层返回码按 IDL 原样返回。协议层返回非零错误码时抛出 TarsRpcException，通过 getServerCode() 读取。同步调用的本地 I/O 失败包装为 TarsRpcException，异步失败通过 ExecutionException.getCause() 获取。

## 服务端推送

在发送订阅请求前注册。PushNotice 是由 IDL 生成的结构体，服务端发送它的字段编码。也可以直接注册接收 byte[] 的回调。

```java
import com.qq.tars.client.push.PushCallback;

client.setPushCallback(PushCallback.typed(PushNotice::new, notice -> {
    // 此处位于回调线程，操作 UI 时切换到主线程。
    System.out.println(notice.text);
}));
```

请求号 0 的推送和普通响应共用连接。独立的单线程队列按接收顺序分发，队列容量为 maxInFlight，满时丢弃新通知。回调异常不会中断请求。调用 client.setPushCallback(null) 可注销。需要监听断线时可实现 PushCallback 的 onClose 和 onReconnect。客户端保留回调，业务订阅需在新连接上重新发起。客户端不会自动重放请求或补发通知。

## 单连接并发

同一服务的多个线程可以共用一个 TarsClient，同步和异步调用可以混用。写线程逐帧发送，无需等待上一次响应。读线程按请求编号分发乱序响应。每次调用应使用独立的 out 参数。自定义编解码方法应尽快返回，避免在读写线程里同步调用同一个客户端。

- 原四参数构造函数和已有的轻量代理均可继续使用，无需重新生成。默认最多同时有 32 个未完成调用，包含排队、写入和等待响应的请求。第五个参数 maxInFlight 可调整上限，示例设为 64。超出上限时提交立即抛出 RejectedExecutionException。
- 超时从提交开始，包含排队时间。取消或超时只结束该次调用，有其他请求时连接继续使用。最后一个已分配连接的请求取消或超时且没有其他待处理请求时，客户端关闭连接。迟到或重复的响应会被丢弃。Future.get 的等待超时本身不会取消调用。
- 断线、写入停滞、非法帧头或响应编号超出已发送范围会导致该连接上的请求失败。尚未分配连接的请求可重新建连。客户端不会自动重发，超时或取消也无法保证服务端没有执行。单个响应体解码失败只影响对应请求。
- close 会取消所有未完成的调用并释放连接和线程。关闭后不能再提交请求。
- 仅支持明文 TCP 直连，适用于受信网络或已有安全隧道的环境。暂不包含 TLS、注册中心、负载均衡、TUP v2/v3 和 Android 服务端。单帧上限为 10 MiB，包含 4 字节长度头。

## 验证

在 TarsJava 根目录执行。客户端生成器单独指定，Java 测试服务使用原有锁定编译器。

```bash
export ANDROID_TARSC="$PWD/tars-android/build/tools/tarsc"
(cd ../protoc && go build -o "$ANDROID_TARSC" ./cmd/tarsc)
./gradlew :tars-android:test
bash interop/android/run.sh
```

单元测试在一个 Socket 上收齐 32 个异步请求或 8 个线程的同步请求后倒序回包，逐个核对结果。互操作用例还会连续提交 24 个异步调用，逐个核对返回值和 out 参数。

脚本启动真实的 InteropJavaServer，在 JVM 上调用后自动关闭。若要同时在 Android 模拟器运行，先启动模拟器并设置以下环境变量。使用 adb devices 确认序列号。

```bash
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/build-tools/34.0.0:$PATH"
export ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
export TARS_ANDROID_SERIAL=emulator-5554
bash interop/android/run.sh
```

脚本用 D8 生成最低 API 21 的 DEX，通过 adb 和 app_process 在 ART 运行。已验证 API 34 ARM64 模拟器。API 21 实机、打包 APK 和 R8 压缩仍待验证。用例见 [AndroidRpcSmoke.java](../interop/android/AndroidRpcSmoke.java)，包含 ping、同步、异步、上下文参数、嵌套结构、容器、缺省值、业务返回码、服务端错误、多个 out 和单向通知。

模拟器模式还可在脚本后追加宿主机上的测试端口，例如 `bash interop/android/run.sh 18081 18082 18083`。每个服务必须实现同一份 `interop/idl/interop.tars` 和测试语义。用例会修改测试服务的单向计数器，请仅指定测试实例。
