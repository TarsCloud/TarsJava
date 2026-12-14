plugins {
    java
    application
    id("tars-idl")
    id("tars-native")
}

description = "Tars Native Server Example - Zero-Reflection GraalVM Native Image"

tarsIdl {
    idlDir.set(layout.projectDirectory.dir("src/main/tars"))
    packagePrefix.set("com.qq.tars.example.")
    mode.set("servant")
}

application {
    mainClass.set("com.qq.tars.example.native_server.NativeServerMain")
}

dependencies {
    implementation(project(":tars-core"))
    implementation(project(":tars-netty"))

    testImplementation(libs.junit)
}

graalvmNative {
    binaries {
        named("main") {
            imageName.set("tars-native-server")
            mainClass.set("com.qq.tars.example.native_server.NativeServerMain")
        }
    }
}
