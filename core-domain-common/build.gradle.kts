plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    explicitApi()
    jvm()
    js { nodejs() }
    compilerOptions {
        allWarningsAsErrors = true
    }
    sourceSets {
        commonMain {
            kotlin.srcDir("../core-domain/src/main/kotlin")
            dependencies {
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.kotlinx.coroutines.core)
            }
        }
    }
}
