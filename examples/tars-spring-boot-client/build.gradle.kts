plugins {
    java
    id("tars-idl")
}

description = "Tars Spring Boot Client Example"

tarsIdl {
    idlDir.set(layout.projectDirectory.dir("src/main/resources"))
    packagePrefix.set("com.tencent.tars.client.")
    mode.set("all")
}

dependencies {
    implementation(project(":spring:tars-spring-boot-starter"))

    testImplementation(libs.junit)
}
