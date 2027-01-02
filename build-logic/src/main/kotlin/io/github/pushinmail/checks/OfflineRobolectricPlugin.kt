package io.github.pushinmail.checks

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.file.FileCollection
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.testing.Test
import org.gradle.process.CommandLineArgumentProvider

class OfflineRobolectricPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        val catalog = project.extensions.getByType(VersionCatalogsExtension::class.java).named("libs")
        val runtime = project.configurations.create("robolectricRuntime") {
            isCanBeConsumed = false
            isTransitive = false
        }
        project.dependencies.add(runtime.name, catalog.findLibrary("robolectric-android").get())
        project.tasks.withType(Test::class.java).configureEach {
            jvmArgumentProviders.add(OfflineRuntimeArguments(runtime))
        }
    }
}

private class OfflineRuntimeArguments(@get:Classpath val runtime: FileCollection) : CommandLineArgumentProvider {
    override fun asArguments(): List<String> = listOf(
        "-Drobolectric.offline=true",
        "-Drobolectric.dependency.dir=${runtime.singleFile.parent}"
    )
}
