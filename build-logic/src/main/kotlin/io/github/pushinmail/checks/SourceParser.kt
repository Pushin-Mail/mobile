package io.github.pushinmail.checks

import org.jetbrains.kotlin.CoreEnvironmentDeprecation
import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.jetbrains.kotlin.com.intellij.lang.java.JavaLanguage
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer
import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.PsiErrorElement
import org.jetbrains.kotlin.com.intellij.psi.PsiFile
import org.jetbrains.kotlin.com.intellij.psi.PsiFileFactory
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.cli.create
import org.jetbrains.kotlin.idea.KotlinLanguage
import org.jetbrains.kotlin.lexer.KtTokens

fun isParsedSource(path: String): Boolean = path.substringAfterLast('.', "") in setOf("kt", "kts", "java")

class SourceParser : AutoCloseable {
    private val lifetime = Disposer.newDisposable()
    private val files = createFileFactory()

    fun parse(path: String, text: String): ParsedSource {
        val language = if (path.endsWith(".java")) JavaLanguage.INSTANCE else KotlinLanguage.INSTANCE
        val content = text.replace("\r\n", "\n")
        return ParsedSource(checkNotNull(files.createFileFromText(path.substringAfterLast('/'), language, content)))
    }

    override fun close() = Disposer.dispose(lifetime)

    @OptIn(CoreEnvironmentDeprecation::class)
    private fun createFileFactory(): PsiFileFactory {
        val configuration = CompilerConfiguration.create(messageCollector = MessageCollector.NONE)
        val environment = KotlinCoreEnvironment.createForProduction(lifetime, configuration, EnvironmentConfigFiles.JVM_CONFIG_FILES)
        return PsiFileFactory.getInstance(environment.project)
    }
}

class ParsedSource(private val file: PsiFile) {
    fun commentLines(): List<Int> =
        linesOf(PsiTreeUtil.collectElementsOfType(file, PsiComment::class.java).filterNot(::isPlainShebang))

    fun syntaxErrorLines(): List<Int> = linesOf(PsiTreeUtil.collectElementsOfType(file, PsiErrorElement::class.java))

    fun hardcodedTextLines(): List<Int> = linesOf(findHardcodedText(file))

    private fun isPlainShebang(comment: PsiComment): Boolean =
        comment.tokenType == KtTokens.SHEBANG_COMMENT && "//" !in comment.text

    private fun linesOf(elements: Collection<PsiElement>): List<Int> = elements
        .map { element -> file.text.substring(0, element.textRange.startOffset).count { it == '\n' } + 1 }
        .distinct()
}
