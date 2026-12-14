plugins {
    java
    application
    id("tars-idl")
}

description = "Tars Quickstart Client Example"

tarsIdl {
    idlDir.set(layout.projectDirectory.dir("src/main/resources"))
    packagePrefix.set("com.qq.tars.quickstart.client.")
    mode.set("client")
}

application {
    mainClass.set("com.qq.tars.quickstart.domain.Main")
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
