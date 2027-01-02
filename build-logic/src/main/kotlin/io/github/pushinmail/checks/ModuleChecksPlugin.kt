package io.github.pushinmail.checks

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.provider.MapProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.testing.Test
import org.gradle.work.DisableCachingByDefault

private val proprietaryGroups = listOf("com.google.android.gms", "com.google.firebase", "com.google.mlkit", "com.google.android.play")

fun isProprietaryGroup(group: String): Boolean = proprietaryGroups.any { group == it || group.startsWith("$it.") }

fun isFossClasspath(configurationName: String): Boolean =
    Regex("(?i)(compile|runtime)Classpath$").containsMatchIn(configurationName) &&
        !configurationName.contains("gms", ignoreCase = true)

class ModuleChecksPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        project.dependencyLocking.lockAllConfigurations()
        project.tasks.withType(Test::class.java).configureEach { blockNetwork() }
        project.tasks.register("checkFossDependencies", FossDependencyTask::class.java) {
            group = "verification"
            description = "Rejects Google Play Services, Firebase and ML Kit on every non-gms classpath"
            project.configurations
                .filter { it.isCanBeResolved && isFossClasspath(it.name) }
                .forEach { configuration ->
                    modulesByClasspath.put(configuration.name, configuration.incoming.resolutionResult.rootComponent.map(::externalModules))
                }
        }
    }

    private fun Test.blockNetwork() {
        systemProperty("socksProxyHost", "127.0.0.1")
        systemProperty("socksProxyPort", "9")
    }
}

private fun externalModules(root: ResolvedComponentResult): Set<String> {
    val seen = mutableSetOf(root)
    val pending = ArrayDeque(listOf(root))
    while (pending.isNotEmpty()) {
        pending.removeFirst().dependencies
            .filterIsInstance<ResolvedDependencyResult>()
            .map { it.selected }
            .filter(seen::add)
            .forEach(pending::add)
    }
    return seen.mapNotNull { it.id as? ModuleComponentIdentifier }.map { "${it.group}:${it.module}" }.toSortedSet()
}

@DisableCachingByDefault(because = "The comparison is faster than a cache lookup")
abstract class FossDependencyTask : DefaultTask() {
    @get:Input
    abstract val modulesByClasspath: MapProperty<String, Set<String>>

    @TaskAction
    fun check() {
        val problems = modulesByClasspath.get().flatMap { (classpath, modules) ->
            modules.filter { isProprietaryGroup(it.substringBefore(':')) }.map { "$path: $classpath contains $it" }
        }
        if (problems.isNotEmpty()) throw GradleException(problems.joinToString("\n"))
    }
}
