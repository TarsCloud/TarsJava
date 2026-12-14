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
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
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
    fun platformSubdir(): Pair<String, String> {
        val osName = System.getProperty("os.name").lowercase()
        val archName = System.getProperty("os.arch").lowercase()
        val osPart = when {
            osName.contains("mac") || osName.contains("darwin") -> "darwin"
            osName.contains("win") -> "windows"
            else -> "linux"
        }
        val archPart = when (archName) {
            "aarch64", "arm64" -> "arm64"
            else -> "amd64"
        }
        val binName = if (osPart == "windows") "tarsc.exe" else "tarsc"
        return "$osPart-$archPart" to binName
    }

    fun resolveCandidateBinary(rootDir: File): File {
        val (platformDir, binName) = platformSubdir()
        return File(rootDir, "tools/tarsc-bin/$platformDir/$binName")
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

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val tarscBinary: RegularFileProperty

    @get:Internal
    abstract val tarscCandidatePath: Property<String>

    @get:Internal
    abstract val protocDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    protected abstract val execOperations: ExecOperations

    @get:Inject
    protected abstract val fileSystemOperations: FileSystemOperations

    @TaskAction
    fun generate() {
        val outDir = outputDir.get().asFile
        val inputFiles = tarsFiles.files
            .filter { it.isFile && it.extension.equals("tars", ignoreCase = true) }
            .sortedBy { it.absolutePath }

        if (inputFiles.isEmpty()) {
            outDir.mkdirs()
            logger.info("No .tars IDL files found for {}; skipping tarsc code generation.", path)
            return
        }

        val effectiveMode = mode.get().trim().lowercase()
        if (effectiveMode !in setOf("all", "servant", "client")) {
            throw GradleException(
                "Invalid tarsIdl.mode '$effectiveMode'. Expected one of: all, servant, client."
            )
        }

        if (outDir.exists()) {
            fileSystemOperations.delete {
                delete(outDir)
            }
        }
        outDir.mkdirs()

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
        commonArgs.add("java:${outDir.absolutePath}")
        inputFiles.forEach { commonArgs.add(it.absolutePath) }

        val resolvedBin = tarscBinary.orNull?.asFile?.takeIf { it.isFile }
            ?: tarscCandidatePath.orNull?.let { File(it) }?.takeIf { it.isFile }

        if (resolvedBin != null) {
            if (!resolvedBin.canExecute()) {
                resolvedBin.setExecutable(true)
            }
            logger.lifecycle("Generating Tars Java sources ({} IDL file(s)) via {}", inputFiles.size, resolvedBin)
            execOperations.exec {
                commandLine(listOf(resolvedBin.absolutePath) + commonArgs)
            }
        } else {
            val goProtocDir = protocDir.get().asFile
            if (!goProtocDir.isDirectory) {
                throw GradleException(
                    "Could not find tarsc binary at '${tarscCandidatePath.orNull}' " +
                        "and fallback Go compiler directory '${goProtocDir.absolutePath}' does not exist."
                )
            }
            logger.lifecycle(
                "Prebuilt tarsc binary not found at '{}'; falling back to `go run ./cmd/tarsc` in {}",
                tarscCandidatePath.orNull,
                goProtocDir
            )
            execOperations.exec {
                workingDir = goProtocDir
                commandLine(listOf("go", "run", "./cmd/tarsc") + commonArgs)
            }
        }
    }
}
