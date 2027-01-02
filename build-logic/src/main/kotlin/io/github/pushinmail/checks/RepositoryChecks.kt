package io.github.pushinmail.checks

import java.io.File

fun findRepositoryProblems(root: File, files: Iterable<File>): List<String> = files.sortedBy { it.path }.flatMap { file ->
    val path = file.relativeTo(root).invariantSeparatorsPath
    checkFile(root, path, file)
}

private fun checkFile(root: File, path: String, file: File): List<String> {
    val isMainSource = Regex("\\.(kt|java)$").containsMatchIn(path) && Regex("/src/(?!test|androidTest)[^/]+/").containsMatchIn(path)
    return buildList {
        if (isCommentCheckedFile(path)) {
            addAll(findCommentLines(path, file.readText()).map { "$path:$it: source comment" })
        }
        if (path.endsWith(".md")) {
            addAll(findBrokenLinks(path, file.readText()) { lookUp(root, it) })
        }
        if (path.substringAfterLast('.') in setOf("json", "yml", "yaml")) {
            findDataSyntaxError(path, file.readText())?.let(::add)
        }
        if (isMainSource && path.startsWith("app/")) addAll(findHardcodedComposeText(path, file.readText()))
        if (isMainSource && path.startsWith("core-domain/")) addAll(findPlatformReferences(path, file.readText()))
    }
}

private fun lookUp(root: File, path: String): RepositoryPath {
    val rootPath = root.toPath().toAbsolutePath().normalize()
    val file = root.resolve(path)
    return when {
        !rootPath.resolve(path).normalize().startsWith(rootPath) -> RepositoryPath.Missing
        !file.exists() -> RepositoryPath.Missing
        file.isFile && path.endsWith(".md") -> RepositoryPath.Markdown(file.readText())
        else -> RepositoryPath.Other
    }
}
