object ProxyTypeSyncAnalyzer {
    data class Inputs(
        val coreAdaptersGo: String,
        val coreProxyParserGo: String,
        val coreGroupParserGo: String,
        val coreConfigGo: String,
        val appProxyKt: String,
        val appSourceGo: String,
        val appStructuredModelsKt: String,
    )

    data class Result(
        val coreAdapterConstants: Set<String>,
        val coreAdapterTypes: Set<String>,
        val appProxyTypes: Set<String>,
        val coreNodeTypes: Set<String>,
        val appNodeTypes: Set<String>,
        val appOverrideNodeTypes: Set<String>,
        val coreGroupTypes: Set<String>,
        val appGroupTypes: Set<String>,
        val appOverrideGroupTypes: Set<String>,
        val coreBuiltinNames: Set<String>,
        val appBuiltinNames: Set<String>,
        val issues: List<String>,
    )

    fun analyze(inputs: Inputs): Result {
        val coreAdapterConstants = adapterTypeConstants(inputs.coreAdaptersGo)
        val coreAdapterTypes = adapterTypeStrings(inputs.coreAdaptersGo)
        val appProxyTypes = appEnumTypeNames(inputs.appProxyKt)
        val coreNodeTypes = proxyParserTypes(inputs.coreProxyParserGo)
        val appNodeTypes = normalizeCases(inputs.appSourceGo, "func normalizeProxyType(")
        val appOverrideNodeTypes =
            kotlinListValues(inputs.appStructuredModelsKt, "OverrideProxyTypePresets")
        val coreGroupTypes = acceptedGroupTypes(inputs.coreGroupParserGo)
        val appGroupTypes = normalizeCases(inputs.appSourceGo, "func normalizeGroupType(")
        val appOverrideGroupTypes =
            kotlinListValues(inputs.appStructuredModelsKt, "OverrideProxyGroupTypePresets")
        val coreBuiltinNames = builtinProxyNames(inputs.coreConfigGo)
        val appBuiltinNames = normalizeCases(inputs.appSourceGo, "func normalizeBuiltinProxyName(")

        val issues = mutableListOf<String>()
        if ("Unknown" !in appProxyTypes) {
            issues += "Proxy.Type is missing the Unknown fallback entry"
        }
        val constantsMissingFromString = (coreAdapterConstants - coreAdapterTypes).sorted()
        val stringOnlyTypes = (coreAdapterTypes - coreAdapterConstants).sorted()
        if (constantsMissingFromString.isNotEmpty()) {
            issues +=
                "core AdapterType constants missing from String(): ${constantsMissingFromString.joinToString()}"
        }
        if (stringOnlyTypes.isNotEmpty()) {
            issues +=
                "core AdapterType.String() outputs not in constants: ${stringOnlyTypes.joinToString()}"
        }
        compare(
            label = "core AdapterType strings vs Proxy.Type",
            expected = coreAdapterTypes,
            actual = appProxyTypes - "Unknown",
            issues = issues,
        )
        compare(
            label = "core node parser types vs normalizeProxyType",
            expected = coreNodeTypes,
            actual = appNodeTypes,
            issues = issues,
        )
        compare(
            label = "core node parser types vs OverrideProxyTypePresets",
            expected = coreNodeTypes,
            actual = appOverrideNodeTypes,
            issues = issues,
        )
        compare(
            label = "core group parser types vs normalizeGroupType",
            expected = coreGroupTypes,
            actual = appGroupTypes,
            issues = issues,
        )
        compare(
            label = "core group parser types vs OverrideProxyGroupTypePresets",
            expected = coreGroupTypes,
            actual = appOverrideGroupTypes,
            issues = issues,
        )
        compare(
            label = "core builtin proxy names vs normalizeBuiltinProxyName",
            expected = coreBuiltinNames,
            actual = appBuiltinNames,
            issues = issues,
        )

        return Result(
            coreAdapterConstants = coreAdapterConstants,
            coreAdapterTypes = coreAdapterTypes,
            appProxyTypes = appProxyTypes,
            coreNodeTypes = coreNodeTypes,
            appNodeTypes = appNodeTypes,
            appOverrideNodeTypes = appOverrideNodeTypes,
            coreGroupTypes = coreGroupTypes,
            appGroupTypes = appGroupTypes,
            appOverrideGroupTypes = appOverrideGroupTypes,
            coreBuiltinNames = coreBuiltinNames,
            appBuiltinNames = appBuiltinNames,
            issues = issues,
        )
    }

    private fun compare(
        label: String,
        expected: Set<String>,
        actual: Set<String>,
        issues: MutableList<String>,
    ) {
        val missing = (expected - actual).sorted()
        val extra = (actual - expected).sorted()
        if (missing.isNotEmpty()) {
            issues += "$label: missing in app: ${missing.joinToString()}"
        }
        if (extra.isNotEmpty()) {
            issues += "$label: app-only values: ${extra.joinToString()}"
        }
    }

    private fun adapterTypeStrings(source: String): Set<String> {
        val function = findFunctionBlock(source, "func (at AdapterType) String() string")
        return Regex("""case\s+[A-Za-z_][A-Za-z0-9_]*:\s*return\s+"([^"]+)"""")
            .findAll(function)
            .map { it.groupValues[1] }
            .toSet()
    }

    private fun adapterTypeConstants(source: String): Set<String> {
        val anchor = source.indexOf("Direct AdapterType = iota")
        require(anchor >= 0) { "AdapterType const block not found" }
        val end = source.indexOf(')', anchor)
        require(end >= 0) { "AdapterType const block end not found" }
        return source
            .substring(anchor, end)
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("//") }
            .map { it.substringBefore(' ').substringBefore('\t') }
            .toSet()
    }

    private fun proxyParserTypes(source: String): Set<String> {
        val function = findFunctionBlock(source, "func ParseProxy(")
        return quotedCaseLabels(function)
    }

    private fun acceptedGroupTypes(source: String): Set<String> {
        val function = findFunctionBlock(source, "func ParseProxyGroup(")
        val switchBlock = findSwitchBlock(function, "switch groupOption.Type")
        val caseRegex = Regex("""(?m)^\s*case\s+(.+?):\s*$""")
        val matches = caseRegex.findAll(switchBlock).toList()
        val accepted = mutableSetOf<String>()
        matches.forEachIndexed { index, match ->
            val bodyStart = match.range.last + 1
            val bodyEnd = matches.getOrNull(index + 1)?.range?.first ?: switchBlock.length
            val body = switchBlock.substring(bodyStart, bodyEnd)
            if (!Regex("""return\s+New[A-Za-z0-9_]+\(""").containsMatchIn(body)) {
                return@forEachIndexed
            }
            accepted += extractQuoted(match.groupValues[1])
        }
        return accepted
    }

    private fun builtinProxyNames(source: String): Set<String> {
        return Regex("""proxies\["([A-Z0-9_-]+)"\]\s*=\s*adapter\.NewProxy\(outbound\.New""")
            .findAll(source)
            .map { it.groupValues[1] }
            .toSet()
    }

    private fun appEnumTypeNames(source: String): Set<String> {
        val enumStart = source.indexOf("enum class Type")
        require(enumStart >= 0) { "enum class Type not found" }
        val openBrace = source.indexOf('{', enumStart)
        require(openBrace >= 0) { "enum class Type body not found" }
        val closeBrace = matchingBrace(source, openBrace)
        val block = source.substring(openBrace, closeBrace + 1)
        return Regex("""(?m)^\s*([A-Za-z_][A-Za-z0-9_]*)\((?:true|false)\)[,;]?\s*$""")
            .findAll(block)
            .map { it.groupValues[1] }
            .toSet()
    }

    private fun normalizeCases(source: String, signature: String): Set<String> {
        val function = findFunctionBlock(source, signature)
        return quotedCaseLabels(function)
    }

    private fun kotlinListValues(source: String, valName: String): Set<String> {
        val start = source.indexOf("val $valName")
        require(start >= 0) { "Kotlin list not found: $valName" }
        val end = source.indexOf(')', start)
        require(end >= 0) { "Kotlin list end not found: $valName" }
        return extractQuoted(source.substring(start, end)).toSet()
    }

    private fun quotedCaseLabels(block: String): Set<String> {
        return Regex("""(?m)^\s*case\s+(.+?):\s*$""")
            .findAll(block)
            .flatMap { extractQuoted(it.groupValues[1]).asSequence() }
            .toSet()
    }

    private fun extractQuoted(text: String): List<String> =
        Regex(""""([^"]+)"""").findAll(text).map { it.groupValues[1] }.toList()

    private fun findFunctionBlock(source: String, signature: String): String {
        val signatureIndex = source.indexOf(signature)
        require(signatureIndex >= 0) { "signature not found: $signature" }
        val openBrace = source.indexOf('{', signatureIndex + signature.length)
        require(openBrace >= 0) { "body not found for: $signature" }
        val closeBrace = matchingBrace(source, openBrace)
        return source.substring(openBrace, closeBrace + 1)
    }

    private fun findSwitchBlock(source: String, marker: String): String {
        val markerIndex = source.indexOf(marker)
        require(markerIndex >= 0) { "switch not found: $marker" }
        val openBrace = source.indexOf('{', markerIndex + marker.length)
        require(openBrace >= 0) { "switch body not found: $marker" }
        val closeBrace = matchingBrace(source, openBrace)
        return source.substring(openBrace, closeBrace + 1)
    }

    private fun matchingBrace(source: String, openIndex: Int): Int {
        var depth = 0
        var index = openIndex
        var inString = false
        var inChar = false
        var inLineComment = false
        var inBlockComment = false
        var escaped = false
        while (index < source.length) {
            val char = source[index]
            val next = source.getOrNull(index + 1)
            if (inLineComment) {
                if (char == '\n') inLineComment = false
                index++
                continue
            }
            if (inBlockComment) {
                if (char == '*' && next == '/') {
                    inBlockComment = false
                    index += 2
                } else {
                    index++
                }
                continue
            }
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (char == '\\') {
                    escaped = true
                } else if (char == '"') {
                    inString = false
                }
                index++
                continue
            }
            if (inChar) {
                if (escaped) {
                    escaped = false
                } else if (char == '\\') {
                    escaped = true
                } else if (char == '\'') {
                    inChar = false
                }
                index++
                continue
            }
            when {
                char == '/' && next == '/' -> {
                    inLineComment = true
                    index += 2
                }
                char == '/' && next == '*' -> {
                    inBlockComment = true
                    index += 2
                }
                char == '"' -> {
                    inString = true
                    index++
                }
                char == '\'' -> {
                    inChar = true
                    index++
                }
                char == '{' -> {
                    depth++
                    index++
                }
                char == '}' -> {
                    depth--
                    if (depth == 0) return index
                    index++
                }
                else -> index++
            }
        }
        error("Unbalanced braces starting at $openIndex")
    }
}
