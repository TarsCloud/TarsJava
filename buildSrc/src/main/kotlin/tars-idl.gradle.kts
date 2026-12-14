import com.qq.tars.gradle.GenerateTarsJavaTask
import com.qq.tars.gradle.TarsIdlExtension
import com.qq.tars.gradle.TarscLocator

plugins {
    java
}

val tarsIdlExtension = extensions.create<TarsIdlExtension>("tarsIdl")

val defaultTarsDir = project.file("src/main/tars")
val resourcesDir = project.file("src/main/resources")
val hasResourceTars = resourcesDir.isDirectory &&
    resourcesDir.walkTopDown().any { it.isFile && it.extension.equals("tars", ignoreCase = true) }

tarsIdlExtension.idlDir.convention(
    if (defaultTarsDir.exists() || !hasResourceTars) {
        layout.projectDirectory.dir("src/main/tars")
    } else {
        layout.projectDirectory.dir("src/main/resources")
    }
)
tarsIdlExtension.packagePrefix.convention("")
tarsIdlExtension.mode.convention("all")
tarsIdlExtension.outputDir.convention(layout.buildDirectory.dir("generated-src/tars/java"))

val tarscCandidate = TarscLocator.resolveCandidateBinary(rootProject.projectDir)

val generateTarsJava = tasks.register<GenerateTarsJavaTask>("generateTarsJava") {
    group = "build"
    description = "Compile Tars IDL (.tars) files into zero-reflection Java sources using tarsc"

    tarsFiles.from(
        tarsIdlExtension.idlDir.asFileTree.matching {
            include("**/*.tars")
        }
    )
    includeDirs.from(tarsIdlExtension.includeDirs)
    packagePrefix.set(tarsIdlExtension.packagePrefix)
    mode.set(tarsIdlExtension.mode)
    outputDir.set(tarsIdlExtension.outputDir)
    tarscCandidatePath.set(tarscCandidate.absolutePath)
    tarscBinary.fileProvider(providers.provider { tarscCandidate.takeIf { it.isFile } })
    protocDir.set(rootProject.layout.projectDirectory.dir("tools/protoc"))
}

sourceSets.named("main") {
    java.srcDir(generateTarsJava.flatMap { it.outputDir })
}

tasks.named("compileJava") {
    dependsOn(generateTarsJava)
}

tasks.matching { it.name == "sourcesJar" }.configureEach {
    dependsOn(generateTarsJava)
}
