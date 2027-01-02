package io.github.pushinmail.checks

import java.io.File

fun findRepositoryProblems(root: File, files: Iterable<File>): List<String> = SourceParser().use { parser ->
    files.sortedBy { it.path }.flatMap { file ->
        checkFile(root, file.relativeTo(root).invariantSeparatorsPath, file, parser)
    }
}

private fun checkFile(root: File, path: String, file: File, parser: SourceParser): List<String> {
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
        if (isParsedSource(path)) {
            val source = parser.parse(path, file.readText())
            addAll(source.commentLines().map { "$path:$it: source comment" })
            addAll(source.syntaxErrorLines().map { "$path:$it: the parser cannot read this line" })
            if (isMainSource && path.startsWith("app/")) {
                addAll(source.hardcodedTextLines().map { "$path:$it: user-visible text belongs in string resources" })
            }
        }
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
