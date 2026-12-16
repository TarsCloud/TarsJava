pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
    plugins {
        id("org.springframework.boot") version "4.2.0"
        // org.graalvm.buildtools.native is provided via buildSrc (tars-native convention plugin)
        // so subprojects can apply either `id("tars-native")` or `id("org.graalvm.buildtools.native")`
        // without plugin version conflicts.
    }
}

rootProject.name = "tars-parent"

// Enable version catalog
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

// Core modules
include("tars-codec")
include("tars-android")
include("tars-common-api")
include("tars-netty")
include("core")
project(":core").name = "tars-core"
include("tars-plugins")

// Spring Boot 4 / Spring Cloud 5 modules
include("spring")
project(":spring").name = "tars-spring-parent"
include("spring:tars-spring-boot-starter")
include("spring:tars-spring-cloud-starter")
include("spring:tars-http-extension")

// Native image support
include("tars-native")

// Aggregation module
include("tars-all")

// Examples
include("examples")
project(":examples").name = "tars-examples"
include("examples:quickstart-client")
include("examples:quickstart-server")
include("examples:stress-server")
include("examples:tars-spring-boot-client")
include("examples:tars-spring-boot-http-server")
include("examples:tars-spring-boot-server")
include("examples:tars-spring-cloud-client")
include("examples:tars-spring-cloud-server")
include("examples:tars-native-server")
include("examples:tars-native-client")
include("examples:tars-native-spring-server")

// Cross-language 4x4 interoperability test suite (C++, Rust, Java, Go)
include("interop")
