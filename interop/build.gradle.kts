import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent

plugins {
    java
}

description = "Tars Java 4-language (C++, Rust, Java, Go) cross-language interoperability test suite"

dependencies {
    implementation(project(":tars-core"))
    implementation(project(":tars-netty"))
    implementation(project(":tars-common-api"))

    testImplementation("junit:junit:4.13.2")
}

val generatedTarsJavaDir = layout.buildDirectory.dir("generated-src/tars/java")
val interopIdlFile = file("idl/interop.tars")

fun resolveTarscExecutable(): File? {
    val osName = System.getProperty("os.name").lowercase()
    val archName = System.getProperty("os.arch").lowercase()
    val osPart = when {
        osName.contains("mac") || osName.contains("darwin") -> "darwin"
        osName.contains("win") -> "windows"
        else -> "linux"
    }
    val archPart = when {
        archName == "aarch64" || archName == "arm64" -> "arm64"
        else -> "amd64"
    }
    val binName = if (osPart == "windows") "tarsc.exe" else "tarsc"
    val candidate = rootProject.file("tools/tars-maven-plugin/src/main/resources/bin/$osPart-$archPart/$binName")
    return if (candidate.isFile) candidate else null
}

val generateInteropJava by tasks.registering(Exec::class) {
    group = "build"
    description = "Compile idl/interop.tars into Java bindings using tarsc"
    inputs.file(interopIdlFile)
    outputs.dir(generatedTarsJavaDir)

    doFirst {
        val outDir = generatedTarsJavaDir.get().asFile
        outDir.mkdirs()
        val tarscBin = resolveTarscExecutable()
        if (tarscBin != null) {
            tarscBin.setExecutable(true)
            commandLine(
                tarscBin.absolutePath,
                "--java-package-prefix=com.qq.tars.interop.gen.",
                "-o", "java:${outDir.absolutePath}",
                interopIdlFile.absolutePath
            )
        } else {
            workingDir = rootProject.file("tools/protoc")
            commandLine(
                "go", "run", "./cmd/tarsc",
                "--java-package-prefix=com.qq.tars.interop.gen.",
                "-o", "java:${outDir.absolutePath}",
                interopIdlFile.absolutePath
            )
        }
    }
}

sourceSets {
    main {
        java {
            srcDir(generatedTarsJavaDir)
        }
    }
}

tasks.named("compileJava") {
    dependsOn(generateInteropJava)
}

tasks.named("sourcesJar") {
    dependsOn(generateInteropJava)
}

tasks.named<Test>("test") {
    testLogging {
        events = setOf(TestLogEvent.PASSED, TestLogEvent.FAILED, TestLogEvent.SKIPPED)
        exceptionFormat = TestExceptionFormat.FULL
        showStandardStreams = true
    }
    systemProperty("tars.repo.root", rootProject.projectDir.absolutePath)
    systemProperty("tars.interop.dir", projectDir.absolutePath)
}
