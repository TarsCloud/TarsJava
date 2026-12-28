package com.qq.tars.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.File
import javax.inject.Inject

/**
 * Configuration extension for the `tars-idl` Gradle convention plugin.
 *
 * Example:
 * ```kotlin
 * plugins {
 *     id("tars-idl")
 * }
 *
 * tarsIdl {
 *     idlDir.set(layout.projectDirectory.dir("src/main/tars"))
 *     packagePrefix.set("com.example.gen.")
 *     mode.set("all") // all | servant | client
 *     outputDir.set(layout.buildDirectory.dir("generated-src/tars/java"))
 * }
 * ```
 */
abstract class TarsIdlExtension {
    abstract val idlDir: DirectoryProperty
    abstract val packagePrefix: Property<String>
    abstract val mode: Property<String>
    abstract val outputDir: DirectoryProperty
    abstract val includeDirs: ConfigurableFileCollection
}

object TarscLocator {
    fun select(root: File, ensure: Boolean = false, offline: Boolean = false): File {
        val scripts = root.resolve("scripts")
        val command = if (File.separatorChar == '\\') {
            listOf("powershell.exe", "-NoProfile", "-NonInteractive", "-File",
                scripts.resolve("install-tarsc.ps1").path, if (ensure) "-Ensure" else "-Resolve")
        } else {
            listOf("sh", scripts.resolve("install-tarsc.sh").path, if (ensure) "--ensure" else "--resolve")
        }
        val builder = ProcessBuilder(command)
        if (offline) builder.environment()["TARSC_OFFLINE"] = "1"
        val process = builder.start()
        // The installer prints diagnostics on stderr and only the path on stdout.
        val diagnostics = java.util.concurrent.CompletableFuture.supplyAsync {
            process.errorStream.bufferedReader().use { it.readText().trimEnd() }
        }
        val result = process.inputStream.bufferedReader().use { it.readText().trimEnd() }
        val status = process.waitFor()
        val message = diagnostics.get()
        if (status != 0) throw GradleException("Cannot resolve host tarsc: $message")
        val tool = File(result)
        if (!tool.isAbsolute || !tool.isFile || !tool.canExecute()) {
            throw GradleException("Invalid tarsc path: $result")
        }
        return tool
    }
}

abstract class GenerateTarsJavaTask : DefaultTask() {

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val tarsFiles: ConfigurableFileCollection

    @get:InputFiles
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val includeDirs: ConfigurableFileCollection

    @get:Input
    @get:Optional
    abstract val packagePrefix: Property<String>

    @get:Input
    abstract val mode: Property<String>

    @get:Optional
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val tarscBinary: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:OutputFile
    abstract val generatedFiles: RegularFileProperty

    @get:Inject
    protected abstract val execOperations: ExecOperations

    @get:Inject
    protected abstract val fileSystemOperations: FileSystemOperations

    // Only prune paths recorded by the previous successful run for this directory.
    private fun publish(stage: File) {
        val root = outputDir.get().asFile.canonicalFile
        val index = generatedFiles.get().asFile
        val current = stage.walkTopDown().filter { it.isFile }
            .map { it.relativeTo(stage).invariantSeparatorsPath }.toSortedSet()
        val previous = if (index.isFile) index.readLines() else emptyList()
        root.mkdirs()
        fileSystemOperations.copy {
            from(stage)
            into(root)
        }
        if (previous.firstOrNull() == root.path) {
            for (name in previous.drop(1) - current) {
                val stale = root.resolve(name)
                if (stale.isFile && stale.canonicalFile.startsWith(root) && !stale.delete()) {
                    throw GradleException("Could not remove obsolete generated source: $stale")
                }
            }
        }
        index.parentFile.mkdirs()
        index.writeText((listOf(root.path) + current).joinToString("\n"))
    }

    @TaskAction
    fun generate() {
        val stage = temporaryDir.resolve("generated")
        fileSystemOperations.delete { delete(stage) }
        stage.mkdirs()
        val inputFiles = tarsFiles.files
            .filter { it.isFile && it.extension.equals("tars", ignoreCase = true) }
            .sortedBy { it.absolutePath }

        if (inputFiles.isEmpty()) {
            publish(stage)
            logger.info("No .tars IDL files found for {}; skipping tarsc code generation.", path)
            return
        }

        val effectiveMode = mode.get().trim().lowercase()
        if (effectiveMode !in setOf("all", "servant", "client")) {
            throw GradleException(
                "Invalid tarsIdl.mode '$effectiveMode'. Expected one of: all, servant, client."
            )
        }

        val commonArgs = mutableListOf<String>()
        commonArgs.add("--no-color")
        val prefix = packagePrefix.orNull?.trim().orEmpty()
        if (prefix.isNotEmpty()) {
            commonArgs.add("--java-package-prefix=$prefix")
        }
        commonArgs.add("--java-mode=$effectiveMode")

        includeDirs.files
            .filter { it.isDirectory }
            .sortedBy { it.absolutePath }
            .forEach { dir ->
                commonArgs.add("-I")
                commonArgs.add(dir.absolutePath)
            }

        commonArgs.add("-o")
        commonArgs.add("java:${stage.absolutePath}")
        inputFiles.forEach { commonArgs.add(it.absolutePath) }

        val resolvedBin = tarscBinary.get().asFile
        logger.lifecycle("Generating Tars Java sources ({} IDL file(s)) via {}", inputFiles.size, resolvedBin)
        execOperations.exec {
            commandLine(listOf(resolvedBin.absolutePath) + commonArgs)
        }
        publish(stage)
    }
}
