plugins {
    `java-library`
}

description = "Lightweight direct TCP client for TARS on Android and Java"

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(8)
    // Preserve synthetic constructor parameter names for older Android D8 builds.
    options.compilerArgs.add("-parameters")
}

// Compile the public body contracts and wire header from TarsJava without
// pulling in the RPC server, Netty or Java 21 dependencies.
sourceSets.main {
    java {
        srcDir(rootProject.file("tars-common-api/src/main/java"))
        include("com/qq/tars/android/**")
        include("com/qq/tars/common/support/Holder.java")
        include("com/qq/tars/client/rpc/PendingRequests.java")
        include("com/qq/tars/client/push/PushCallback.java")
        include("com/qq/tars/rpc/protocol/tars/TarsBodyReader.java")
        include("com/qq/tars/rpc/protocol/tars/TarsBodyWriter.java")
        include("com/qq/tars/rpc/protocol/tars/TarsPacketHeader.java")
    }
}

dependencies {
    api(project(":tars-codec"))
    testImplementation(libs.junit)
}

publishing.publications.named<MavenPublication>("mavenJava") {
    pom.description.set(project.description)
}

val offlineZip by tasks.registering(Zip::class) {
    group = "distribution"
    description = "Bundle the client and standalone codec for offline applications"
    into("libs") { from(tasks.jar, configurations.runtimeClasspath) }
    from("README.md", rootProject.file("LICENSE"))
    from(rootProject.file("interop/kotlin/hello.tars")) { into("interop/kotlin") }
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

tasks.assemble { dependsOn(offlineZip) }
