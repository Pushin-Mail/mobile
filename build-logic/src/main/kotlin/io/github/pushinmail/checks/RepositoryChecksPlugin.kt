package io.github.pushinmail.checks

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

class RepositoryChecksPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        project.tasks.register("checkRepository", RepositoryCheckTask::class.java) {
            group = "verification"
            description = "Rejects comments, broken links, invalid JSON or YAML, hardcoded text and platform leaks"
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
    @get:Internal
    abstract val repositoryRoot: DirectoryProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val checkedFiles: ConfigurableFileCollection

    @TaskAction
    fun check() {
        val problems = findRepositoryProblems(repositoryRoot.get().asFile, checkedFiles.files)
        if (problems.isNotEmpty()) throw GradleException(problems.joinToString("\n"))
    }
}
