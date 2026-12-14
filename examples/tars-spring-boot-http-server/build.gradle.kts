plugins {
    java
    id("tars-idl")
}

description = "Tars Spring Boot HTTP Server Example"

tarsIdl {
    idlDir.set(layout.projectDirectory.dir("src/main/resources"))
    packagePrefix.set("com.tencent.tars.client.")
    mode.set("client")
}

dependencies {
    implementation(project(":spring:tars-http-extension"))

    testImplementation(libs.junit)
}
