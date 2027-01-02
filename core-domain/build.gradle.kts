import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    explicitApi()
    compilerOptions {
        jvmTarget = JvmTarget.fromTarget(libs.versions.jvmTarget.get())
        allWarningsAsErrors = true
    }
}

java {
    sourceCompatibility = JavaVersion.toVersion(libs.versions.jvmTarget.get())
    targetCompatibility = JavaVersion.toVersion(libs.versions.jvmTarget.get())
}

sourceSets["test"].resources.srcDir(rootProject.file("conformance"))
kotlin.sourceSets["test"].kotlin.srcDir("src/testShared/kotlin")

dependencies {
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
}

val parityTestPattern = "**/CoreParityTest.class"

tasks.test {
    exclude(parityTestPattern)
}

tasks.register<Test>("parityCheck") {
    group = "verification"
    description = "Compares the Kotlin rules with results that Core generated."
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    include(parityTestPattern)
    val cases = providers.gradleProperty("parityCases")
    inputs.property("parityCases", cases).optional(true)
    outputs.upToDateWhen { false }
    testLogging {
        showStandardStreams = true
        exceptionFormat = TestExceptionFormat.FULL
    }
    doFirst {
        systemProperty("parityCases", checkNotNull(cases.orNull) { "Pass -PparityCases=<file written by scripts/generate-parity-cases.mjs>" })
    }
}
