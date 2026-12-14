package com.qq.tars.gradle

import org.gradle.api.file.Directory
import org.gradle.api.file.ProjectLayout
import org.gradle.api.file.RegularFile
import org.gradle.jvm.toolchain.JavaInstallationMetadata
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.jvm.toolchain.JavaLauncher
import java.io.File

data class ResolvedGraalVmHome(
    val source: String,
    val homeDir: File,
    val nativeImageBinary: File?
)

object GraalVmSdkLocator {

    private fun isWindows(): Boolean = System.getProperty("os.name").lowercase().contains("win")

    fun findNativeImageBinary(homeDir: File): File? {
        if (!homeDir.isDirectory) return null
        val binDir = File(homeDir, "bin")
        val candidates = if (isWindows()) {
            listOf("native-image.cmd", "native-image.exe", "native-image")
        } else {
            listOf("native-image")
        }
        return candidates.map { File(binDir, it) }.firstOrNull { it.isFile }
    }

    fun resolve(
        graalvmHomeProp: String?,
        graalvmHomeEnv: String?,
        javaHomeEnv: String?
    ): ResolvedGraalVmHome? {
        val candidates = listOfNotNull(
            graalvmHomeProp?.trim()?.takeIf { it.isNotEmpty() }?.let { "-PgraalvmHome" to File(it) },
            graalvmHomeEnv?.trim()?.takeIf { it.isNotEmpty() }?.let { "GRAALVM_HOME" to File(it) },
            javaHomeEnv?.trim()?.takeIf { it.isNotEmpty() }?.let { "JAVA_HOME" to File(it) }
        )
        if (candidates.isEmpty()) return null

        // Respect explicit priority: -PgraalvmHome > GRAALVM_HOME > JAVA_HOME.
        // If the highest-priority candidate is set, return it directly (with its native-image check),
        // or if -PgraalvmHome wasn't set and GRAALVM_HOME wasn't set, JAVA_HOME is checked.
        val (source, dir) = candidates.first()
        return ResolvedGraalVmHome(source, dir, findNativeImageBinary(dir))
    }

    fun createJavaLauncher(layout: ProjectLayout, homeDir: File): JavaLauncher {
        val dir = layout.projectDirectory.dir(homeDir.absolutePath)
        val javaExeName = if (isWindows()) "bin/java.exe" else "bin/java"
        val javaExe = dir.file(javaExeName)
        val currentHome = runCatching { File(System.getProperty("java.home")).canonicalFile }.getOrNull()
        val targetHome = runCatching { homeDir.canonicalFile }.getOrNull()
        val isCurrent = currentHome != null && currentHome == targetHome
        val metadata = GraalVmInstallationMetadata(
            installationDirectory = dir,
            current = isCurrent
        )
        return GraalVmJavaLauncher(metadata, javaExe)
    }
}

private class GraalVmInstallationMetadata(
    private val installationDirectory: Directory,
    private val current: Boolean
) : JavaInstallationMetadata {
    override fun getLanguageVersion(): JavaLanguageVersion = JavaLanguageVersion.of(21)
    override fun getJavaRuntimeVersion(): String = System.getProperty("java.runtime.version", "21")
    override fun getJvmVersion(): String = System.getProperty("java.vm.version", "21")
    override fun getVendor(): String = "GraalVM"
    override fun getInstallationPath(): Directory = installationDirectory
    override fun isCurrentJvm(): Boolean = current
}

private class GraalVmJavaLauncher(
    private val installationMetadata: JavaInstallationMetadata,
    private val executable: RegularFile
) : JavaLauncher {
    override fun getMetadata(): JavaInstallationMetadata = installationMetadata
    override fun getExecutablePath(): RegularFile = executable
}
