buildscript {
    configurations.classpath {
        resolutionStrategy.activateDependencyLocking()
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    id("pushinmail.offline-robolectric") apply false
    id("pushinmail.repository-checks")
}

subprojects {
    apply(plugin = "pushinmail.module-checks")
}

tasks.register("verifyOffline") {
    group = "verification"
    description = "Runs every offline gate for foss and compiles gms"
    dependsOn(
        "checkRepository",
        gradle.includedBuild("build-logic").task(":test"),
        ":core-domain:test",
        ":core-domain-common:compileCommonMainKotlinMetadata",
        ":app:assembleFossDebug",
        ":app:assembleFossRelease",
        ":app:testFossDebugUnitTest",
        ":app:lintFossDebug",
        ":app:compileGmsDebugKotlin"
    )
    dependsOn(subprojects.map { "${it.path}:checkFossDependencies" })
    dependsOn(listOf("core-data", "connectors", "ai-runtime").map { ":$it:testDebugUnitTest" })
}
