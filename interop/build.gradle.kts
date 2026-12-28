import com.qq.tars.gradle.TarscLocator
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent

plugins {
    java
    application
    id("tars-idl")
    id("tars-native")
}

description = "Tars Java 4-language (C++, Rust, Java, Go) cross-language interoperability test suite"

tarsIdl {
    idlDir.set(layout.projectDirectory.dir("idl"))
    packagePrefix.set("com.qq.tars.interop.gen.")
    mode.set("all")
}

application {
    mainClass.set("com.qq.tars.interop.InteropJavaServer")
}

dependencies {
    implementation(project(":tars-core"))
    implementation(project(":tars-netty"))
    implementation(project(":tars-common-api"))

    testImplementation(libs.junit)
}

graalvmNative {
    binaries {
        named("main") {
            imageName.set("interop-java-server")
            mainClass.set("com.qq.tars.interop.InteropJavaServer")
        }
        register("client") {
            imageName.set("interop-java-client")
            mainClass.set("com.qq.tars.interop.InteropJavaClient")
            classpath.from(tasks.named("jar"), configurations.runtimeClasspath)
        }
    }
}

val compilerRoot = rootProject.projectDir
val tarscOffline = gradle.startParameter.isOffline
val external = providers.provider { TarscLocator.select(compilerRoot, ensure = true, offline = tarscOffline) }

tasks.named<Test>("test") {
    inputs.file(external)
    doFirst { environment("TARSC_EXECUTABLE", external.get().absolutePath) }
    testLogging {
        events = setOf(TestLogEvent.PASSED, TestLogEvent.FAILED, TestLogEvent.SKIPPED)
        exceptionFormat = TestExceptionFormat.FULL
        showStandardStreams = true
    }
    systemProperty("tars.repo.root", rootProject.projectDir.absolutePath)
    systemProperty("tars.interop.dir", projectDir.absolutePath)
}

// Opt-in smoke test. Gradle 8.14.9 already ships the Kotlin compiler used here.
tasks.register<Exec>("checkKotlinRpc") {
    group = "verification"
    description = "Generate Kotlin bindings and exercise the Java runtime on loopback"
    dependsOn(":examples:tars-native-server:installDist")
    doFirst { environment("TARSC_EXECUTABLE", external.get().absolutePath) }
    environment("KOTLIN_HOME", requireNotNull(gradle.gradleHomeDir).absolutePath)
    environment("JAVA_BIN", File(System.getProperty("java.home"), "bin/java").absolutePath)
    commandLine("bash", "kotlin/run.sh")
}
