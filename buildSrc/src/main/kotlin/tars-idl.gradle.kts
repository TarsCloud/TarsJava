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

val compilerRoot = rootProject.projectDir
val tarscOffline = gradle.startParameter.isOffline
val compilerInputs = tarsIdlExtension.idlDir.asFileTree.matching { include("**/*.tars") }
val externalTarsc = providers.provider {
    if (compilerInputs.isEmpty) null else TarscLocator.select(compilerRoot, ensure = true, offline = tarscOffline)
}
val generateTarsJava = tasks.register<GenerateTarsJavaTask>("generateTarsJava") {
    group = "build"
    description = "Compile Tars IDL (.tars) files into zero-reflection Java sources using tarsc"

    tarsFiles.from(compilerInputs)
    inputs.file(compilerRoot.resolve("tarsc.lock"))
    includeDirs.from(tarsIdlExtension.includeDirs)
    packagePrefix.set(tarsIdlExtension.packagePrefix)
    mode.set(tarsIdlExtension.mode)
    outputDir.set(tarsIdlExtension.outputDir)
    generatedFiles.set(layout.buildDirectory.file("tars-idl/generated-files.txt"))
    tarscBinary.set(layout.file(externalTarsc))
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
