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

tasks.named<Test>("test") {
    testLogging {
        events = setOf(TestLogEvent.PASSED, TestLogEvent.FAILED, TestLogEvent.SKIPPED)
        exceptionFormat = TestExceptionFormat.FULL
        showStandardStreams = true
    }
    systemProperty("tars.repo.root", rootProject.projectDir.absolutePath)
    systemProperty("tars.interop.dir", projectDir.absolutePath)
}
