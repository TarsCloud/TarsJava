# TarsJava 2.0 使用统一 tarsc（预览）

在 Java 仓库根目录使用 JDK 21 和 Gradle Wrapper。默认使用项目锁校验本机编译器，生成代码不需要 Go。

有 IDL 输入时，生成任务按需安装编译器。`checkTarsc` 只检查本机。Gradle 的 `--offline` 会禁止下载，`TARSC_AUTO_INSTALL=0` 会禁用自动安装。

```bash
set -e
unset TARSC_EXECUTABLE TARSC_BIN
./gradlew :interop:generateTarsJava
./gradlew checkTarsc
./gradlew :interop:compileJava :examples:tars-native-client:compileJava :examples:tars-native-server:compileJava
./gradlew :interop:checkKotlinRpc
```

直接指定程序后，生成 Java 和 Kotlin 源码无需 Go。首次构建需准备 Gradle 依赖，缓存齐全后可加 --offline。旧环境变量 TARSC_BIN 仍可用。两个变量指向不同文件、文件不存在或不可执行都会报错。

| Gradle 任务或配置 | 作用 |
|---|---|
| generateTarsJava | 按原有 src/main/tars 或资源目录查找 .tars，默认输出到 build/generated-src/tars/java |
| tarsIdl.mode | all 同时生成两端，client 生成代理，servant 生成服务端接口和分发器 |
| tarsIdl.packagePrefix | 保留包名前缀，例如 com.qq.tars.interop.gen. |
| tarsIdl.includeDirs | 声明额外引用目录，以便 Gradle 跟踪引用变化 |

Gradle 跟踪编译器文件、参数、输入与声明的引用目录。编译器成功后才复制临时产物，按 build/tars-idl/generated-files.txt 删除上次生成但此次不再生成的文件。请勿直接编辑生成文件。首次切换若旧产物没有清单，可在专用构建目录执行 clean。

checkKotlinRpc 使用 Bash 和 Gradle 自带的 Kotlin 编译器，将 interop/kotlin/hello.tars 生成到临时目录。在本机回环地址启动 TarsJava，通过同步、Promise、协程调用后输出 KOTLIN_RPC_OK。它不要求业务项目启用 Kotlin 插件。

跨语言矩阵仍需 Go、C++、Rust，以及 TARSGO_DIR、TARSCPP_INSTALL_DIR、TARSRUST_DIR 对应的源码和 SDK。运行 `./gradlew :interop:test --tests '*CrossLanguageInteropTest'`，确认日志出现 16/16，依赖缺失导致跳过不能视为通过。

恢复旧实现请使用旧发行包。旧 Maven 教程适用于仍依赖 tars-maven-plugin 的项目。
