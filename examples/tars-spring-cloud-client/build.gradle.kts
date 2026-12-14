plugins {
    java
    id("tars-idl")
}

description = "Tars Spring Cloud Client Example"

tarsIdl {
    idlDir.set(layout.projectDirectory.dir("src/main/tars"))
    packagePrefix.set("com.qq.tars.springcloud.test.")
    mode.set("client")
}

dependencies {
    implementation(project(":spring:tars-spring-cloud-starter"))
    implementation(project(":tars-core"))

    testImplementation(libs.junit)
}
