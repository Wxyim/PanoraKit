import java.io.File
import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

abstract class ProxyTypeSyncValidationTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val coreAdaptersFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val coreProxyParserFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val coreGroupParserFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val coreConfigFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val appProxyModelFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val appSourceFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val appStructuredModelsFile: RegularFileProperty

    @get:OutputFile abstract val reportFile: RegularFileProperty

    init {
        group = "verification"
        description =
            "Warns when Proxy.Type and preview type normalizers drift from the bundled mihomo core."
    }

    @TaskAction
    fun validateProxyTypeSync() {
        val inputs =
            ProxyTypeSyncAnalyzer.Inputs(
                coreAdaptersGo = coreAdaptersFile.get().asFile.readText(),
                coreProxyParserGo = coreProxyParserFile.get().asFile.readText(),
                coreGroupParserGo = coreGroupParserFile.get().asFile.readText(),
                coreConfigGo = coreConfigFile.get().asFile.readText(),
                appProxyKt = appProxyModelFile.get().asFile.readText(),
                appSourceGo = appSourceFile.get().asFile.readText(),
                appStructuredModelsKt = appStructuredModelsFile.get().asFile.readText(),
            )
        val result =
            try {
                ProxyTypeSyncAnalyzer.analyze(inputs)
            } catch (error: RuntimeException) {
                val message =
                    "Proxy type sync check could not parse the core/app sources: ${error.message}"
                logger.warn(message)
                val reportHandle: File = reportFile.get().asFile
                reportHandle.parentFile?.mkdirs()
                reportHandle.writeText("[proxy-type-sync] WARNINGS\n$message\n")
                return
            }
        val report = buildReport(result)
        val reportHandle: File = reportFile.get().asFile
        reportHandle.parentFile?.mkdirs()
        reportHandle.writeText(report)
        if (result.issues.isNotEmpty()) {
            logger.warn(
                buildString {
                    appendLine("Proxy type sync drift detected (non-blocking):")
                    result.issues.forEach { appendLine(" - $it") }
                    append("Report: ${reportHandle.invariantSeparatorsPath}")
                }
            )
        }
    }

    private fun buildReport(result: ProxyTypeSyncAnalyzer.Result): String = buildString {
        appendLine(
            if (result.issues.isEmpty()) "[proxy-type-sync] OK" else "[proxy-type-sync] WARNINGS"
        )
        appendLine("core AdapterType constants: ${result.coreAdapterConstants.size}")
        appendLine("core AdapterType strings: ${result.coreAdapterTypes.size}")
        appendLine("app Proxy.Type entries: ${result.appProxyTypes.size}")
        appendLine("core node parser types: ${result.coreNodeTypes.size}")
        appendLine("app normalizeProxyType cases: ${result.appNodeTypes.size}")
        appendLine("app OverrideProxyTypePresets entries: ${result.appOverrideNodeTypes.size}")
        appendLine("core group parser types: ${result.coreGroupTypes.size}")
        appendLine("app normalizeGroupType cases: ${result.appGroupTypes.size}")
        appendLine(
            "app OverrideProxyGroupTypePresets entries: ${result.appOverrideGroupTypes.size}"
        )
        appendLine("core builtin names: ${result.coreBuiltinNames.size}")
        appendLine("app normalizeBuiltinProxyName cases: ${result.appBuiltinNames.size}")
        if (result.issues.isNotEmpty()) {
            appendLine("warnings:")
            result.issues.forEach { appendLine(" - $it") }
        }
    }
}
