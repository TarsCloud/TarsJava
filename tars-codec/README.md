# tars-codec

Java、Kotlin 和 Android 可以使用同一个独立 JAR 编解码 TARS 结构体。没有第三方运行时依赖。此模块只提供二进制编解码，RPC、服务发现、TUP 包封装仍由相应 SDK 提供。

## 构建和引用

在 TarsJava 根目录使用 JDK 21 和仓库的 Gradle Wrapper。独立包以 Java 8 为编译目标。

```bash
./gradlew :tars-codec:build
./gradlew :tars-codec:publishToMavenLocal
```

本地发布后在工程的依赖仓库中启用 `mavenLocal()`。版本以 [版本目录](../gradle/libs.versions.toml) 为准。离线工程也可以直接引用 `tars-codec/build/libs/tars-codec-2.0.0.jar`。

```kotlin
dependencies {
    implementation("com.tencent.tars:tars-codec:2.0.0")
}
```

**已有 TarsJava RPC 工程保持原依赖即可。** `tars-common-api` 包含完整 Netty 流及相同包名的协议类。独立 JAR 和 `tars-common-api` 只能选一套放在同一运行时类路径。混用可能造成重复类或缺少 ByteBuf 方法。已有 Android 工程替换旧 TUP 编解码库时也要避免重复类。依赖旧 SDK 的 RPC 工程继续使用原 SDK。

## 生成结构体

以只包含数据结构的 IDL 为例。

```text
module Demo {
    struct Msg {
        0 require int id;
        1 optional string text;
    };
};
```

| 目标 | 命令 | 运行库入口 |
| --- | --- | --- |
| Java | `tarsc --java_out=gen Demo.tars` | com.qq.tars.protocol.tars |
| Kotlin | `tarsc --kotlin_out=gen Demo.tars` | 同 Java，保留 Kotlin 标准库 |
| Android | `tars2android --dir=gen Demo.tars` 或 `tarsc --android_out=gen Demo.tars` | com.tars.tup.tars 兼容层 |
| Android 直接使用 Java 包名 | `tarsc --android_out=runtime=tarsjava:gen Demo.tars` | com.qq.tars.protocol.tars |

将所选目标的生成文件加入源码目录。含 interface 的 Java 和 Kotlin 工程如果同时编译 RPC 代理和服务端代码，仍需要完整 SDK。Android 默认只生成数据类型。添加 `--client` 可生成 [tars-android](../tars-android/README.md) 的直连 RPC 客户端。新生成的 Android 类通过 newInit 创建嵌套对象。旧生成类缺少该方法时使用无参构造器，开启代码压缩时应保留这些构造器，或重新生成代码。兼容范围为 tars2android 的结构体源码。

```java
import com.qq.tars.protocol.tars.TarsInputStream;
import prx.Demo.Msg;

Msg msg = new Msg(42, "你好");
byte[] wire = msg.toByteArray();
Msg copy = new Msg();
copy.readFrom(new TarsInputStream(wire));
```

## 维护与验证

- `src/shared/java` 包含字段编码规则、容器、结构体基类、显示及比较工具、异常和注解。独立模块和 tars-common-api 均直接编译此目录。
- `src/main/java` 使用字节数组和 ByteBuffer。服务端保留原有 Netty ByteBuf、直接内存、VarHandle 与 UTF-8 快速路径。
- `src/sharedTest/java` 对两个后端运行相同的协议测试。执行 `./gradlew :tars-codec:test :tars-common-api:test :tars-netty:test :tars-core:test`。
- Android 以 API 21 为 D8 最低目标，实测为 API 34 ARM64 模拟器 ART。尚未覆盖 API 21 设备、真机和 R8 压缩后的 APK。

### 对比服务端热路径

在 TarsJava 根目录执行。用 OLD 指定改造前的 tars-common-api JAR。探针只编译一次，复用已有二进制调用新旧实现，分别测堆缓冲区和直接缓冲区的整数、长整数、UTF-8 字符串、双精度浮点往返。每轮 30 万次，预热 6 轮后取 11 轮的中位数。正式比较应在同一空闲机器上交替启动多个 JVM。此探针不测网络吞吐和完整 RPC 延迟。

```bash
./gradlew :examples:tars-native-server:installDist
LIB=examples/tars-native-server/build/install/tars-native-server/lib
NEW=tars-common-api/build/libs/tars-common-api-2.0.0.jar
OUT=$(mktemp -d)
javac -cp "${OLD:?set OLD}:$LIB/*" -d "$OUT" tars-codec/bench/NettyRoundTrip.java
for jar in "$OLD" "$NEW"; do
    java -Xms256m -Xmx256m -cp "$OUT:$jar:$LIB/*" NettyRoundTrip
done
```
