import com.qq.tars.gradle.GraalVmSdkLocator
import org.gradle.api.GradleException
import org.graalvm.buildtools.gradle.tasks.BuildNativeImageTask

plugins {
    id("org.graalvm.buildtools.native")
}

val configuredGraalvmHomeProp = providers.gradleProperty("graalvmHome").orNull
val configuredGraalvmHomeEnv = providers.environmentVariable("GRAALVM_HOME").orNull
val configuredJavaHomeEnv = providers.environmentVariable("JAVA_HOME").orNull
val resolvedGraalVm = GraalVmSdkLocator.resolve(
    configuredGraalvmHomeProp,
    configuredGraalvmHomeEnv,
    configuredJavaHomeEnv
)
val tarsNativeQuick = providers.gradleProperty("tarsNativeQuick").orNull.equals("true", ignoreCase = true)

graalvmNative {
    // Disable Gradle toolchain auto-detection/downloading so -PgraalvmHome / GRAALVM_HOME / JAVA_HOME
    // works deterministically with locally installed GraalVM SDKs.
    toolchainDetection.set(false)

    binaries.all {
        buildArgs.addAll(
            "--no-fallback",
            "-H:+ReportExceptionStackTraces",
            "-H:+AddAllCharsets"
        )
        if (tarsNativeQuick) {
            buildArgs.add("-Ob")
        }
        if (resolvedGraalVm != null && resolvedGraalVm.nativeImageBinary != null) {
            val homeDir = resolvedGraalVm.homeDir
            javaLauncher.set(GraalVmSdkLocator.createJavaLauncher(layout, homeDir))
            environmentVariables.put("GRAALVM_HOME", homeDir.absolutePath)
            environmentVariables.put("JAVA_HOME", homeDir.absolutePath)
        }
    }
}

// When Spring Boot 4 is applied alongside tars-native, automatically wire Spring Boot's
// AOT-generated META-INF/native-image directories (containing reachability-metadata.json)
// into graalvmNative.binaries.main.configurationFileDirectories after processAotResources runs.
// This ensures GraalVM 21 picks up Spring Boot 4's reachability-metadata.json automatically
// without per-project boilerplate.
pluginManager.withPlugin("org.springframework.boot") {
    pluginManager.withPlugin("org.springframework.boot.aot") {
        pluginManager.withPlugin("java") {
            val aotNativeImageRoot = layout.buildDirectory.dir("resources/aot/META-INF/native-image")
            val aotConfigDirs = tasks.named("processAotResources").map {
                val baseDir = aotNativeImageRoot.get().asFile
                if (!baseDir.isDirectory) {
                    emptyList()
                } else {
                    baseDir.walkTopDown()
                        .filter { it.isFile && it.name.endsWith(".json") }
                        .mapNotNull { it.parentFile }
                        .distinct()
                        .sortedBy { it.absolutePath }
                        .toList()
                }
            }
            graalvmNative {
                binaries {
                    named("main") {
                        configurationFileDirectories.from(aotConfigDirs)
                    }
                }
            }
        }
    }
}

tasks.withType<BuildNativeImageTask>().configureEach {
    val graalvmPropValue = configuredGraalvmHomeProp
    doFirst {
        val current = GraalVmSdkLocator.resolve(
            graalvmPropValue,
            System.getenv("GRAALVM_HOME"),
            System.getenv("JAVA_HOME")
        )
        if (current == null) {
            throw GradleException(
                "GraalVM SDK not found for native-image compilation.\n" +
                    "Configure GraalVM 21 using one of (in priority order):\n" +
                    "  1. -PgraalvmHome=/path/to/graalvm-jdk-21\n" +
                    "  2. GRAALVM_HOME=/path/to/graalvm-jdk-21\n" +
                    "  3. JAVA_HOME=/path/to/graalvm-jdk-21"
            )
        }
        if (current.nativeImageBinary == null) {
            throw GradleException(
                "GraalVM native-image binary not found under ${current.source}=${current.homeDir.absolutePath} " +
                    "(expected '${current.homeDir.absolutePath}/bin/native-image').\n" +
                    "Point -PgraalvmHome, GRAALVM_HOME, or JAVA_HOME to a GraalVM JDK installation that includes native-image."
            )
        }
        logger.lifecycle(
            "Using GraalVM native-image from {} ({}): {}",
            current.source,
            current.homeDir.absolutePath,
            current.nativeImageBinary.absolutePath
        )
    }
}
