# External tarsc for TarsJava 2.0 (preview)

Use JDK 21 and the Gradle wrapper from the checkout. Gradle verifies the host compiler against tarsc.lock and needs no Go toolchain for generation.

Generation tasks install tarsc on demand when IDL inputs exist. `checkTarsc` only checks local tools. Gradle `--offline` prevents downloads and `TARSC_AUTO_INSTALL=0` disables automatic installation.

```bash
set -e
unset TARSC_EXECUTABLE TARSC_BIN
./gradlew :interop:generateTarsJava
./gradlew checkTarsc
./gradlew :interop:compileJava :examples:tars-native-client:compileJava :examples:tars-native-server:compileJava
./gradlew :interop:checkKotlinRpc
```

Java and Kotlin generation with the selected executable needs no Go. Populate Gradle dependencies before using --offline. TARSC_BIN remains an alias. Conflicting paths, missing files and non-executable files fail. The resolver checks the digest.

| Task or setting | Behavior |
|---|---|
| generateTarsJava | Reads .tars inputs from src/main/tars or resources and defaults to build/generated-src/tars/java |
| tarsIdl.mode | all generates both sides, client generates proxies, servant generates interfaces and dispatchers |
| tarsIdl.packagePrefix | Keeps the configured package prefix, for example com.qq.tars.interop.gen. |
| tarsIdl.includeDirs | Declare additional include directories for Gradle change detection |

Gradle tracks the tool, options, inputs and declared includes. After successful generation the task copies staged files and prunes obsolete paths listed in build/tars-idl/generated-files.txt. Do not edit generated files. Use clean on dedicated build directories if switching from an older generator without a file list.

checkKotlinRpc uses Bash and Gradle's Kotlin compiler. It generates interop/kotlin/hello.tars in a temporary directory and exercises synchronous, Promise and coroutine calls over loopback with TarsJava. Look for KOTLIN_RPC_OK. No application Kotlin plugin is required.

The full matrix still needs Go, C++, Rust and the TARSGO_DIR, TARSCPP_INSTALL_DIR and TARSRUST_DIR dependencies. Run `./gradlew :interop:test --tests '*CrossLanguageInteropTest'`. Require 16/16 in the log. Missing dependencies can cause a skipped test.

Restore the previous package for its compiler. Historical Maven tutorials apply to projects using tars-maven-plugin.
