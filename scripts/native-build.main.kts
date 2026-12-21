/*
 * This file is part of MonadBox - A customized edition of YumeBox.
 *
 * MonadBox is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 *
 * Copyright (c) YumeLira 2025 - 2026
 * Copyright (c) MonadBox Contributors 2026 - Present
 *
 */

@file:DependsOn("org.tukaani:xz:1.13")

import java.io.File
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*
import kotlin.concurrent.thread
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream

class ProjectConfig {
    private val properties = Properties()
    private val kernelFile = File("config/kernel.properties")
    private val localFile = File("local.properties")
    private val gradleFile = File("gradle.properties")

    init {
        if (kernelFile.exists()) {
            kernelFile.inputStream().use { properties.load(it) }
        }
        if (localFile.exists()) {
            localFile.inputStream().use { properties.load(it) }
        }
        if (gradleFile.exists()) {
            gradleFile.inputStream().use { properties.load(it) }
        }
    }

    fun getString(key: String, default: String = ""): String {
        return System.getProperty(key)
            ?: System.getenv(key.replace('.', '_').uppercase())
            ?: properties.getProperty(key)
            ?: default
    }

    fun getInt(key: String, default: Int): Int {
        return getString(key, default.toString()).toIntOrNull() ?: default
    }

    fun getBoolean(key: String, default: Boolean): Boolean {
        return getString(key, default.toString()).toBooleanStrictOrNull() ?: default
    }

    fun getCsv(key: String, default: String = ""): List<String> {
        return getString(key, default).split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }
}

object SystemDetector {
    val os: String by lazy {
        val osName = System.getProperty("os.name").lowercase()
        when {
            osName.contains("win") -> "windows"
            osName.contains("mac") -> "darwin"
            osName.contains("linux") -> "linux"
            else -> "unknown"
        }
    }

    val hostTag: String by lazy {
        val arch = System.getProperty("os.arch")
        when (os) {
            "windows" -> "windows-x86_64"
            "darwin" -> if (arch.contains("aarch64")) "darwin-arm64" else "darwin-x86_64"
            "linux" -> "linux-x86_64"
            else -> "linux-x86_64"
        }
    }

    fun checkCommandExists(cmd: String): Boolean {
        return try {
            val process =
                if (os == "windows") {
                    ProcessBuilder("cmd", "/c", "where", cmd).start()
                } else {
                    ProcessBuilder("which", cmd).start()
                }
            process.waitFor() == 0
        } catch (e: Exception) {
            false
        }
    }
}

data class CommandResult(val success: Boolean, val output: String = "", val error: String = "")

object PathBudgetGuard {
    // Keep enough headroom under MAX_PATH for nested generated files.
    private const val windowsWarnLength = 220
    private const val windowsFailLength = 245

    private fun check(path: String, label: String, failOnOverflow: Boolean) {
        if (SystemDetector.os != "windows") return
        val normalized = path.replace('/', '\\')
        val len = normalized.length
        if (len >= windowsFailLength) {
            val message = "[Path][Windows] $label path is too long ($len): $normalized"
            if (failOnOverflow) {
                throw RuntimeException(
                    "$message. Move workspace closer to disk root (for example D:\\src\\YumeBox)."
                )
            }
            println("[WARN] $message")
        } else if (len >= windowsWarnLength) {
            println("[WARN] [Path][Windows] $label path is close to MAX_PATH ($len): $normalized")
        }
    }

    fun warn(path: String, label: String) = check(path, label, failOnOverflow = false)

    fun ensure(path: String, label: String) = check(path, label, failOnOverflow = true)
}

fun copyNativeLibToJni(
    appJniRoot: File,
    abi: String,
    sourceLib: File,
    outputName: String,
    label: String,
) {
    val destDir = File(appJniRoot, abi)
    destDir.mkdirs()
    val destLib = File(destDir, outputName)
    PathBudgetGuard.ensure(destLib.absolutePath, "$label jni output")
    sourceLib.copyTo(destLib, overwrite = true)
    println("[$label] Copied to ${destLib.absolutePath}")
}

fun executeCommand(
    command: List<String>,
    workingDir: File? = null,
    environment: Map<String, String> = emptyMap(),
    printStdout: Boolean = true,
    printStderr: Boolean = true,
    stderrIsError: Boolean = true,
    stdoutPrefix: String? = "[cmd]",
    stderrPrefix: String? = if (stderrIsError) "[err]" else "[cmd]",
): CommandResult {
    return try {
        val processBuilder = ProcessBuilder(command)
        workingDir?.let { processBuilder.directory(it) }
        processBuilder.environment().putAll(environment)

        val process = processBuilder.start()
        val output = StringBuilder()
        val error = StringBuilder()
        val stdoutThread =
            thread(start = true, name = "stdout-reader") {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        output.appendLine(line)
                        if (printStdout) {
                            if (stdoutPrefix != null) {
                                println("$stdoutPrefix $line")
                            } else {
                                println(line)
                            }
                        }
                    }
                }
            }
        val stderrThread =
            thread(start = true, name = "stderr-reader") {
                process.errorStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        error.appendLine(line)
                        if (printStderr) {
                            if (stderrPrefix != null) {
                                println("$stderrPrefix $line")
                            } else {
                                println(line)
                            }
                        }
                    }
                }
            }

        val exitCode = process.waitFor()
        stdoutThread.join()
        stderrThread.join()
        CommandResult(success = exitCode == 0, output = output.toString(), error = error.toString())
    } catch (e: Exception) {
        CommandResult(success = false, error = e.message ?: "Unknown error")
    }
}

class NdkTools(private val config: ProjectConfig) {
    private val sdkDir: File by lazy {
        val path =
            config.getString("sdk.dir", "").takeIf { it.isNotEmpty() }
                ?: System.getenv("ANDROID_HOME")
                ?: System.getenv("ANDROID_SDK_ROOT")
                ?: throw RuntimeException(
                    "Android SDK not found. Please configure sdk.dir or ANDROID_HOME."
                )
        File(path).also { require(it.isDirectory) { "Android SDK not found: ${it.absolutePath}" } }
    }

    val ndkDir: File by lazy {
        val ndkVersion = config.getString("android.ndkVersion", "")
        require(ndkVersion.isNotEmpty()) {
            "android.ndkVersion is not configured. Set it in gradle.properties."
        }
        val ndkPath = File(sdkDir, "ndk/$ndkVersion").absolutePath

        File(ndkPath).also { require(it.isDirectory) { "NDK not found: ${it.absolutePath}" } }
    }

    private val llvmPrebuiltDir: File by lazy {
        val prebuiltRoot = File(ndkDir, "toolchains/llvm/prebuilt")
        require(prebuiltRoot.isDirectory) {
            "LLVM prebuilt toolchain directory not found: ${prebuiltRoot.absolutePath}"
        }

        val preferred =
            listOf(
                    SystemDetector.hostTag,
                    "darwin-x86_64",
                    "darwin-arm64",
                    "linux-x86_64",
                    "windows-x86_64",
                )
                .map { File(prebuiltRoot, it) }
                .firstOrNull { it.isDirectory }
        if (preferred != null) {
            return@lazy preferred
        }

        prebuiltRoot.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }?.firstOrNull()
            ?: throw RuntimeException(
                "No LLVM prebuilt toolchain found under ${prebuiltRoot.absolutePath}"
            )
    }

    fun getClangPath(abi: String): String {
        val triple =
            when (abi) {
                "arm64-v8a" -> "aarch64-linux-android24"
                "armeabi-v7a" -> "armv7a-linux-androideabi24"
                "x86" -> "i686-linux-android24"
                "x86_64" -> "x86_64-linux-android24"
                else -> throw IllegalArgumentException("Unsupported ABI: $abi")
            }
        val ext = if (SystemDetector.os == "windows") ".cmd" else ""
        return File(llvmPrebuiltDir, "bin/${triple}-clang${ext}").absolutePath
    }

    fun getStripPath(): String {
        val ext = if (SystemDetector.os == "windows") ".exe" else ""
        return File(llvmPrebuiltDir, "bin/llvm-strip${ext}").absolutePath
    }

    fun getMinAndroidApi(): Int = maxOf(config.getInt("android.minSdk", 24), 24)

    fun getCmakePath(): String {
        val ext = if (SystemDetector.os == "windows") ".exe" else ""
        val cmakeRoot = File(sdkDir, "cmake")
        require(cmakeRoot.isDirectory) {
            "CMake not found under Android SDK: ${cmakeRoot.absolutePath}"
        }

        val preferred =
            listOf("4.4.5").map { File(cmakeRoot, "$it/bin/cmake$ext") }.firstOrNull { it.isFile }
        if (preferred != null) {
            return preferred.absolutePath
        }

        return cmakeRoot
            .listFiles()
            ?.filter { it.isDirectory }
            ?.sortedByDescending { it.name }
            ?.map { File(it, "bin/cmake$ext") }
            ?.firstOrNull { it.isFile }
            ?.absolutePath
            ?: throw RuntimeException("CMake executable not found under ${cmakeRoot.absolutePath}")
    }

    fun getNinjaPath(): String {
        val ext = if (SystemDetector.os == "windows") ".exe" else ""
        val cmakeRoot = File(sdkDir, "cmake")
        require(cmakeRoot.isDirectory) {
            "CMake not found under Android SDK: ${cmakeRoot.absolutePath}"
        }

        val preferred =
            listOf("4.4.5").map { File(cmakeRoot, "$it/bin/ninja$ext") }.firstOrNull { it.isFile }
        if (preferred != null) {
            return preferred.absolutePath
        }

        return cmakeRoot
            .listFiles()
            ?.filter { it.isDirectory }
            ?.sortedByDescending { it.name }
            ?.map { File(it, "bin/ninja$ext") }
            ?.firstOrNull { it.isFile }
            ?.absolutePath
            ?: throw RuntimeException("Ninja executable not found under ${cmakeRoot.absolutePath}")
    }

    fun getCmakePolicyVersionMinimumArgument(cmakePath: String): String? {
        val versionResult =
            executeCommand(
                command = listOf(cmakePath, "--version"),
                printStdout = false,
                printStderr = false,
            )
        val majorVersion =
            Regex("""cmake version (\d+)\.""")
                .find(versionResult.output)
                ?.groupValues
                ?.getOrNull(1)
                ?.toIntOrNull()

        // The Android NDK's legacy CMake support files still declare compatibility below CMake
        // 3.10.
        // CMake 4 supports this cache variable specifically for unmodified third-party code.
        return if (majorVersion != null && majorVersion >= 4) {
            "-DCMAKE_POLICY_VERSION_MINIMUM=3.10"
        } else {
            null
        }
    }
}

class GoBuilder(private val config: ProjectConfig, private val ndkTools: NdkTools) {
    private val sourceDir = File("lib/native/go/native")
    private val outputDir = File("build/native/go")
    private val appJniRoot = File("build/jniLibs")
    private val goModuleDir = File("lib/native/go")

    private val abiToGoArch =
        mapOf("arm64-v8a" to "arm64", "armeabi-v7a" to "arm", "x86" to "386", "x86_64" to "amd64")

    private val buildTags = config.getCsv("golang.buildTags", "cmfa")
    private val buildFlags = config.getCsv("golang.buildFlags", "-trimpath")

    fun buildAll() {
        if (!sourceDir.exists()) {
            error("[Go] Source directory not found: ${sourceDir.absolutePath}")
        }

        // Refuse the `debug` build tag: it pulls in lib/native/go/native/debug.go which
        // exposes an unauthenticated pprof HTTP server on 0.0.0.0:8888, reachable from
        // the local network. Anyone shipping a release build must not enable it.
        if (buildTags.contains("debug")) {
            throw IllegalStateException(
                "The 'debug' build tag is forbidden in release builds: it would expose " +
                    "an unauthenticated pprof server on 0.0.0.0:8888. Remove 'debug' from " +
                    "golang.buildTags in config/kernel.properties before building."
            )
        }

        PathBudgetGuard.warn(sourceDir.absolutePath, "Go source")
        PathBudgetGuard.warn(outputDir.absolutePath, "Go output root")
        PathBudgetGuard.warn(appJniRoot.absolutePath, "JNI output root")

        val abis = config.getCsv("abi.app.list", "armeabi-v7a,arm64-v8a,x86,x86_64")
        println("[Go] Building for ABIs: ${abis.joinToString()}")

        abis.forEach { abi -> buildForAbi(abi) }
    }

    private fun buildForAbi(abi: String) {
        val arch = abiToGoArch[abi] ?: run { error("[Go] Unsupported ABI: $abi") }

        println("[building] Building for $abi (arch: $arch)...")

        val outputLibDir = File(outputDir, abi)
        outputLibDir.mkdirs()

        val outputFile = File(outputLibDir, "libclash.so")
        PathBudgetGuard.ensure(outputFile.absolutePath, "Go output")

        val env = buildGoEnv(abi)

        val command = buildList {
            add("go")
            add("build")
            add("-buildmode=c-shared")
            if (buildTags.isNotEmpty()) {
                add("-tags=${buildTags.joinToString(",")}")
            }
            addAll(buildFlags)
            add("-o")
            add(outputFile.absolutePath)
            add(".")
        }

        val result =
            executeCommand(
                command = command,
                workingDir = sourceDir,
                environment = env,
                stdoutPrefix = "[building][$abi]",
                stderrPrefix = "[building][$abi]",
                stderrIsError = false,
            )
        if (result.success) {
            stripLibrary(outputFile)
            copyToAppJni(abi, outputFile)
            println("[building] Successfully built $abi")
        } else {
            val reason = result.error.ifBlank { result.output }.trim()
            error("[Go][$abi] Failed to build: $reason")
        }

        check(outputFile.isFile) {
            "[Go][$abi] Output library not found: ${outputFile.absolutePath}"
        }
        check(File(appJniRoot, "$abi/libclash.so").isFile) {
            "[Go][$abi] JNI library was not copied: ${File(appJniRoot, "$abi/libclash.so").absolutePath}"
        }
    }

    private fun buildGoEnv(abi: String): Map<String, String> {
        val arch = abiToGoArch.getValue(abi)
        return mapOf(
            "CGO_ENABLED" to "1",
            "GOOS" to "android",
            "GOARCH" to arch,
            "CC" to ndkTools.getClangPath(abi),
            "CXX" to ndkTools.getClangPath(abi),
            "CGO_CFLAGS" to "-fPIC",
            "CGO_LDFLAGS" to "-fPIC -llog -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384",
            "GOWORK" to "off",
        ) + if (abi == "armeabi-v7a") mapOf("GOARM" to "7") else emptyMap()
    }

    private fun stripLibrary(libFile: File) {
        println("[Go] Stripping ${libFile.name}...")
        val command = listOf(ndkTools.getStripPath(), "--strip-unneeded", libFile.absolutePath)
        executeCommand(command = command, printStdout = false, printStderr = false)
    }

    private fun copyToAppJni(abi: String, sourceLib: File) {
        copyNativeLibToJni(
            appJniRoot = appJniRoot,
            abi = abi,
            sourceLib = sourceLib,
            outputName = "libclash.so",
            label = "Go",
        )

        val generatedHeader = File(sourceLib.parentFile, "libclash.h")
        if (!generatedHeader.exists()) {
            val fallbackHeader = File(goModuleDir, "libclash.h")
            if (fallbackHeader.exists()) {
                fallbackHeader.copyTo(generatedHeader, overwrite = true)
            }
        }
    }
}

class CppBuilder(private val config: ProjectConfig, private val ndkTools: NdkTools) {
    private val sourceDir = File("lib/native/cpp")
    private val goSourceDir = File("lib/native/go/native")
    private val goOutputDir = File("build/native/go")
    private val gitInfoDir = File("build/native/mihomo")
    private val outputDir = File("build/native/cpp")
    private val appJniRoot = File("build/jniLibs")

    fun buildAll() {
        if (!sourceDir.exists()) {
            error("[C++] Source directory not found: ${sourceDir.absolutePath}")
        }

        PathBudgetGuard.warn(sourceDir.absolutePath, "C++ source")
        PathBudgetGuard.warn(outputDir.absolutePath, "C++ output root")
        PathBudgetGuard.warn(appJniRoot.absolutePath, "JNI output root")

        val gitInfoFile = generateGitInfo()
        val abis = config.getCsv("abi.app.list", "armeabi-v7a,arm64-v8a,x86,x86_64")
        println("[C++] Building for ABIs: ${abis.joinToString()}")
        abis.forEach { abi -> buildForAbi(abi, gitInfoFile) }
    }

    fun generateGitInfo(): File {
        val mihomoDir = File("lib/mihomo/mihomo")
        gitInfoDir.mkdirs()

        val gitInfo =
            mutableMapOf(
                "GIT_COMMIT_HASH" to "unknown",
                "GIT_BRANCH" to "unknown",
                "GIT_SUFFIX" to config.getString("external.mihomo.suffix", ""),
                "BUILD_TIMESTAMP" to "",
            )

        if (mihomoDir.exists()) {
            val commitResult =
                executeCommand(
                    command = listOf("git", "rev-parse", "--short", "HEAD"),
                    workingDir = mihomoDir,
                    printStdout = false,
                    printStderr = false,
                )
            if (commitResult.success) {
                gitInfo["GIT_COMMIT_HASH"] = commitResult.output.trim()
            }

            val branchResult =
                executeCommand(
                    command = listOf("git", "branch", "--show-current"),
                    workingDir = mihomoDir,
                    printStdout = false,
                    printStderr = false,
                )
            if (branchResult.success) {
                gitInfo["GIT_BRANCH"] = branchResult.output.trim()
            }
        }

        if (config.getBoolean("external.mihomo.includeTimestamp", false)) {
            gitInfo["BUILD_TIMESTAMP"] = SimpleDateFormat("yyMMdd").format(Date())
        }

        val outputFile = File(gitInfoDir, "git-info.txt")
        outputFile.writeText(gitInfo.entries.joinToString("\n") { "${it.key}=${it.value}" })
        println("[CMake] Generated git-info.txt: ${outputFile.absolutePath}")
        return outputFile
    }

    private fun buildForAbi(abi: String, gitInfoFile: File) {
        val goLibDir = File(goOutputDir, abi)
        val goHeader = File(goLibDir, "libclash.h")
        val goLibrary = File(goLibDir, "libclash.so")
        if (!goHeader.exists() || !goLibrary.exists()) {
            error("[C++][$abi] Go outputs missing at ${goLibDir.absolutePath}")
        }

        println("[building] Building for $abi (C++)...")
        val buildDir = File(outputDir, abi)
        val objDir = File(outputDir, "obj/$abi")
        buildDir.mkdirs()
        objDir.mkdirs()
        PathBudgetGuard.ensure(buildDir.absolutePath, "CMake build dir")
        PathBudgetGuard.ensure(objDir.absolutePath, "CMake output dir")

        val cmakePath = ndkTools.getCmakePath()
        val ninjaPath = ndkTools.getNinjaPath()
        val apiLevel = ndkTools.getMinAndroidApi()

        val configureCommand =
            listOf(
                    cmakePath,
                    "-S",
                    sourceDir.absolutePath,
                    "-B",
                    buildDir.absolutePath,
                    "-G",
                    "Ninja",
                    "-DCMAKE_SYSTEM_NAME=Android",
                    "-DCMAKE_SYSTEM_VERSION=$apiLevel",
                    "-DANDROID_PLATFORM=android-$apiLevel",
                    "-DANDROID_ABI=$abi",
                    "-DCMAKE_ANDROID_ARCH_ABI=$abi",
                    "-DANDROID_NDK=${ndkTools.ndkDir.absolutePath}",
                    "-DCMAKE_ANDROID_NDK=${ndkTools.ndkDir.absolutePath}",
                    "-DCMAKE_TOOLCHAIN_FILE=${File(ndkTools.ndkDir, "build/cmake/android.toolchain.cmake").absolutePath}",
                    "-DCMAKE_MAKE_PROGRAM=$ninjaPath",
                    "-DCMAKE_LIBRARY_OUTPUT_DIRECTORY=${objDir.absolutePath}",
                    "-DCMAKE_RUNTIME_OUTPUT_DIRECTORY=${objDir.absolutePath}",
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DGO_SOURCE:STRING=${goSourceDir.absolutePath}",
                    "-DGO_OUTPUT:STRING=${goOutputDir.absolutePath}",
                    "-DMONADBOX_LINKER_FLAGS:STRING=-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384",
                    "-DGIT_INFO_FILE:STRING=${gitInfoFile.absolutePath}",
                )
                .toMutableList()
                .apply {
                    ndkTools.getCmakePolicyVersionMinimumArgument(cmakePath)?.let { add(1, it) }
                }
        val configureResult =
            executeCommand(
                command = configureCommand,
                stdoutPrefix = "[building][$abi][cmake]",
                stderrPrefix = "[building][$abi][cmake]",
                stderrIsError = false,
            )
        if (!configureResult.success) {
            val reason = configureResult.error.ifBlank { configureResult.output }.trim()
            error("[C++][$abi] Failed to configure: $reason")
        }

        val buildResult =
            executeCommand(
                command = listOf(cmakePath, "--build", buildDir.absolutePath, "--target", "bridge"),
                stdoutPrefix = "[building][$abi][cmake]",
                stderrPrefix = "[building][$abi][cmake]",
                stderrIsError = false,
            )
        if (!buildResult.success) {
            val reason = buildResult.error.ifBlank { buildResult.output }.trim()
            error("[C++][$abi] Failed to build: $reason")
        }

        val builtLib = File(objDir, "libbridge.so")
        if (!builtLib.exists()) {
            error("[C++][$abi] Output library not found: ${builtLib.absolutePath}")
        }

        stripLibrary(builtLib)
        copyToAppJni(abi, builtLib)
        check(File(appJniRoot, "$abi/libbridge.so").isFile) {
            "[C++][$abi] JNI library was not copied: ${File(appJniRoot, "$abi/libbridge.so").absolutePath}"
        }
        println("[building][$abi] Successfully built (C++)")
    }

    private fun stripLibrary(libFile: File) {
        executeCommand(
            command = listOf(ndkTools.getStripPath(), "--strip-unneeded", libFile.absolutePath),
            printStdout = false,
            printStderr = false,
        )
    }

    private fun copyToAppJni(abi: String, sourceLib: File) {
        copyNativeLibToJni(
            appJniRoot = appJniRoot,
            abi = abi,
            sourceLib = sourceLib,
            outputName = "libbridge.so",
            label = "C++",
        )
    }
}

private fun verifyNativeOutputs(config: ProjectConfig) {
    val abis = config.getCsv("abi.app.list", "armeabi-v7a,arm64-v8a,x86,x86_64")
    val missing = buildList {
        abis.forEach { abi ->
            listOf(
                    File("build/native/go/$abi/libclash.so"),
                    File("build/native/cpp/obj/$abi/libbridge.so"),
                    File("build/jniLibs/$abi/libclash.so"),
                    File("build/jniLibs/$abi/libbridge.so"),
                )
                .filterNot(File::isFile)
                .forEach { add(it) }
        }
    }
    check(missing.isEmpty()) {
        "Native build completed without all required libraries:\n" +
            missing.joinToString("\n") { "  ${it.absolutePath}" }
    }
}

// ==================== resource-downloader.kts ====================

class ResourceDownloader(private val config: ProjectConfig) {
    private val outputDir = File("build/generated/assets/geo")

    fun downloadGeoFiles() {
        outputDir.mkdirs()
        PathBudgetGuard.warn(outputDir.absolutePath, "Geo asset output")

        // Keep these defaults in sync with mihomo's geox-url defaults.
        val assets =
            listOf(
                AssetInfo(
                    "geoip.dat",
                    config.getString(
                        "asset.geoipdat.url",
                        "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/geoip.dat",
                    ),
                ),
                AssetInfo(
                    "geoip.metadb",
                    config.getString(
                        "asset.geoip.url",
                        "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/geoip.metadb",
                    ),
                ),
                AssetInfo(
                    "geosite.dat",
                    config.getString(
                        "asset.geosite.url",
                        "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/geosite.dat",
                    ),
                ),
                AssetInfo(
                    "ASN.mmdb",
                    config.getString(
                        "asset.asn.url",
                        "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/GeoLite2-ASN.mmdb",
                    ),
                ),
            )

        assets.forEach { asset ->
            if (asset.url.isNotEmpty() && asset.url.startsWith("https://")) {
                downloadFile(asset.name, asset.url, compress = true)
            }
        }
    }

    private data class AssetInfo(val name: String, val url: String)

    private fun downloadFile(name: String, url: String, compress: Boolean = false) {
        try {
            val outputFile = File(outputDir, if (compress) "${name}.xz" else name)
            PathBudgetGuard.ensure(outputFile.absolutePath, "Geo asset")
            if (outputFile.exists() && outputFile.length() > 0L) {
                println("[Geo] Skipping $name, cached output exists: ${outputFile.absolutePath}")
                return
            }

            println("[Geo] Downloading $name from $url...")

            val connection = URL(url).openConnection()
            connection.connect()
            connection.getInputStream().buffered().use { input ->
                if (compress) {
                    outputFile.outputStream().buffered().use { fileOutput ->
                        XZOutputStream(fileOutput, LZMA2Options()).use { xzOutput ->
                            input.copyTo(xzOutput)
                        }
                    }
                    println("[Geo] Downloaded and compressed $name -> ${outputFile.absolutePath}")
                } else {
                    outputFile.outputStream().buffered().use { output -> input.copyTo(output) }
                    println("[Geo] Downloaded $name to ${outputFile.absolutePath}")
                }
            }
        } catch (e: Exception) {
            println("[Geo] Failed to download $name: ${e.message}")
        }
    }
}

fun printUsage() {
    println(
        """
        MonadBox Native Build Tool

        Usage: kotlin scripts/native-build.main.kts [options]

        Options:
          --go       Build Go native libraries
          --cpp      Generate CMake/git info
          --geo      Download and compress GeoIP (DAT + MMDB), GeoSite and ASN assets with XZ
          --clean    Clean build outputs
          --all      Build everything (default)
          --help     Show this help
    """
            .trimIndent()
    )
}

fun cleanBuildOutputs() {
    println("[Clean] Removing build outputs...")
    File("build/native").deleteRecursively()
    File("build/generated").deleteRecursively()
    listOf("geoip.dat.xz", "geoip.metadb.xz", "geosite.dat.xz", "ASN.mmdb.xz").forEach { name ->
        File("build/generated/assets/geo/$name").delete()
    }

    val abis = listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
    abis.forEach { abi ->
        File("jniLibs/$abi/libyume.so").delete()
        File("jniLibs/$abi/libclash.so").delete()
        File("jniLibs/$abi/libbridge.so").delete()
    }
    println("[Clean] Done")
}

val message =
    """
 __   __                             ____                 
 \ \ / /  _   _   _ __ ___     ___  | __ )    ___   __  __
  \ V /  | | | | | '_ ` _ \   / _ \ |  _ \   / _ \  \ \/ /
   | |   | |_| | | | | | | | |  __/ | |_) | | (_) |  >  < 
   |_|    \__,_| |_| |_| |_|  \___| |____/   \___/  /_/\_\
                                                          
"""
        .trimIndent()

fun main(args: Array<String>) {
    if (args.contains("--help")) {
        printUsage()
        return
    }

    println(message)
    println("=== MonadBox Native Build Tool ===")
    println("OS: ${SystemDetector.os}, Host: ${SystemDetector.hostTag}")

    if (args.contains("--clean")) {
        cleanBuildOutputs()
        return
    }

    val config = ProjectConfig()
    val ndkTools = NdkTools(config)

    println("NDK: ${ndkTools.ndkDir.absolutePath}")
    println("Go: ${if (SystemDetector.checkCommandExists("go")) "OK" else "NOT FOUND"}")
    println("XZ library: org.tukaani:xz:1.12")

    val buildGo = args.isEmpty() || args.contains("--all") || args.contains("--go")
    val buildCpp = args.isEmpty() || args.contains("--all") || args.contains("--cpp")
    val downloadGeo = args.isEmpty() || args.contains("--all") || args.contains("--geo")

    if (buildGo) {
        GoBuilder(config, ndkTools).buildAll()
    }

    if (buildCpp) {
        CppBuilder(config, ndkTools).buildAll()
    }

    if (downloadGeo) {
        ResourceDownloader(config).downloadGeoFiles()
    }

    if (buildGo || buildCpp) {
        verifyNativeOutputs(config)
    }

    println("=== Build Complete ===")
}

main(args)
