plugins {
    java
    id("org.springframework.boot")
    id("tars-idl")
    id("tars-native")
}

description = "Tars Native Spring Boot 4.2 Server Example - Zero-Reflection Spring AOT + GraalVM Native Image"

tarsIdl {
    idlDir.set(layout.projectDirectory.dir("src/main/tars"))
    packagePrefix.set("com.qq.tars.example.spring.")
    mode.set("all")
}

dependencies {
    implementation(project(":spring:tars-spring-boot-starter"))

    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
    useJUnitPlatform()
}

springBoot {
    mainClass.set("com.qq.tars.example.spring.NativeSpringServerApplication")
}

graalvmNative {
    binaries {
        named("main") {
            imageName.set("tars-native-spring-server")
        }
    }
}
