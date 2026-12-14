plugins {
    java
    id("tars-idl")
}

description = "Tars Spring Boot Server Example"

tarsIdl {
    idlDir.set(layout.projectDirectory.dir("src/main/resources"))
    packagePrefix.set("com.qq.tars.quickstart.server.")
    mode.set("servant")
}

dependencies {
    implementation(project(":spring:tars-spring-boot-starter"))

    testImplementation(libs.junit)
}
