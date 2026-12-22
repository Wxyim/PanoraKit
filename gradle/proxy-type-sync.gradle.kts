val checkProxyTypeSync =
    tasks.register<ProxyTypeSyncValidationTask>("checkProxyTypeSync") {
        group = "verification"
        description =
            "Warns when Proxy.Type and preview type normalizers drift from the bundled mihomo core."

        coreAdaptersFile.set(layout.projectDirectory.file("lib/mihomo/mihomo/constant/adapters.go"))
        coreProxyParserFile.set(layout.projectDirectory.file("lib/mihomo/mihomo/adapter/parser.go"))
        coreGroupParserFile.set(
            layout.projectDirectory.file("lib/mihomo/mihomo/adapter/outboundgroup/parser.go")
        )
        coreConfigFile.set(layout.projectDirectory.file("lib/mihomo/mihomo/config/config.go"))
        appProxyModelFile.set(
            layout.projectDirectory.file("modules/core/src/main/kotlin/core/model/Proxy.kt")
        )
        appSourceFile.set(layout.projectDirectory.file("lib/native/go/native/config/source.go"))
        appStructuredModelsFile.set(
            layout.projectDirectory.file(
                "modules/feature/override/src/main/kotlin/presentation/util/StructuredModels.kt"
            )
        )
        reportFile.set(layout.buildDirectory.file("reports/proxy-type-sync/report.txt"))
    }

tasks.named("check") { dependsOn(checkProxyTypeSync) }
