package io.github.pushinmail.checks

import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import org.gradle.workers.WorkAction
import org.gradle.workers.WorkParameters
import org.gradle.workers.WorkerExecutor

class RepositoryChecksPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        val sourceParser = project.configurations.create("sourceParser") {
            isCanBeConsumed = false
            resolutionStrategy.activateDependencyLocking()
        }
        val catalog = project.extensions.getByType(VersionCatalogsExtension::class.java).named("libs")
        project.dependencies.add(sourceParser.name, catalog.findLibrary("kotlin-compiler").get())
        project.tasks.register("checkRepository", RepositoryCheckTask::class.java) {
            group = "verification"
            description = "Rejects comments, broken links, invalid JSON or YAML and hardcoded text"
            parserClasspath.from(sourceParser)
            repositoryRoot.set(project.layout.projectDirectory)
            checkedFiles.from(
                project.fileTree(project.projectDir) {
                    exclude("build/**", "*/build/**", "**/.gradle/**", "**/.git/**", ".git", "**/.kotlin/**", "**/.idea/**", "local.properties")
                }
            )
        }
    }
}

@DisableCachingByDefault(because = "The scan is faster than a cache lookup")
abstract class RepositoryCheckTask : DefaultTask() {
    @get:Inject
    abstract val workers: WorkerExecutor

    @get:Classpath
    abstract val parserClasspath: ConfigurableFileCollection

    @get:Internal
    abstract val repositoryRoot: DirectoryProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val checkedFiles: ConfigurableFileCollection

    @TaskAction
    fun check() {
        val task = this
        workers.classLoaderIsolation { classpath.from(parserClasspath) }.submit(RepositoryCheckAction::class.java) {
            repositoryRoot.set(task.repositoryRoot)
            checkedFiles.from(task.checkedFiles)
        }
    }
}

interface RepositoryCheckParameters : WorkParameters {
    val repositoryRoot: DirectoryProperty
    val checkedFiles: ConfigurableFileCollection
}

abstract class RepositoryCheckAction : WorkAction<RepositoryCheckParameters> {
    override fun execute() {
        val problems = findRepositoryProblems(parameters.repositoryRoot.get().asFile, parameters.checkedFiles.files)
        if (problems.isNotEmpty()) throw GradleException(problems.joinToString("\n"))
    }
}
