plugins {
    `kotlin-dsl`
}

kotlin {
    compilerOptions {
        allWarningsAsErrors = true
    }
}

dependencyLocking {
    lockAllConfigurations()
}

dependencies {
    implementation(libs.gson)
    implementation(libs.snakeyaml.engine)
    compileOnly(libs.kotlin.compiler)
    testImplementation(libs.kotlin.compiler)
    testImplementation(libs.junit)
}

gradlePlugin {
    plugins {
        create("repositoryChecks") {
            id = "pushinmail.repository-checks"
            implementationClass = "io.github.pushinmail.checks.RepositoryChecksPlugin"
        }
        create("offlineRobolectric") {
            id = "pushinmail.offline-robolectric"
            implementationClass = "io.github.pushinmail.checks.OfflineRobolectricPlugin"
        }
        create("moduleChecks") {
            id = "pushinmail.module-checks"
            implementationClass = "io.github.pushinmail.checks.ModuleChecksPlugin"
        }
    }
}
