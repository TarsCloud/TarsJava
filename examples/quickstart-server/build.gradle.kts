plugins {
    java
    application
    id("tars-idl")
}

description = "Tars Quickstart Server Example"

tarsIdl {
    idlDir.set(layout.projectDirectory.dir("src/main/resources"))
    packagePrefix.set("com.qq.tars.quickstart.server.")
    mode.set("servant")
}

application {
    mainClass.set("com.qq.tars.quickstart.server.QuickstartServerMain")
}

dependencies {
    implementation(project(":tars-core"))
    implementation(project(":tars-netty"))

    testImplementation(libs.junit)
}

tasks.withType<JavaCompile>().configureEach {
    enabled = true
}

tasks.withType<Jar>().configureEach {
    enabled = true
}
