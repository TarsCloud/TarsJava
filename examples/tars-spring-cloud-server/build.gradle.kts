plugins {
    java
    id("tars-idl")
}

description = "Tars Spring Cloud Server Example"

tarsIdl {
    idlDir.set(layout.projectDirectory.dir("src/main/tars"))
    packagePrefix.set("com.qq.tars.springcloud.test.")
    mode.set("servant")
}

dependencies {
    implementation(project(":spring:tars-spring-cloud-starter"))
    implementation(project(":spring:tars-spring-boot-starter"))
    implementation(project(":tars-core"))

    testImplementation(libs.junit)
}
