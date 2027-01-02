package io.github.pushinmail.checks

import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtIfExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtStringTemplateExpression
import org.jetbrains.kotlin.psi.KtValueArgument
import org.jetbrains.kotlin.psi.KtWhenCondition
import org.jetbrains.kotlin.psi.KtWhenExpression

private val textCalls = setOf("Text", "BasicText")
private val shownNames = setOf("text", "contentDescription", "stateDescription", "label", "title")
private val comparisons = setOf(KtTokens.EQEQ, KtTokens.EXCLEQ, KtTokens.EQEQEQ, KtTokens.EXCLEQEQEQ, KtTokens.IN_KEYWORD, KtTokens.NOT_IN)

internal fun findHardcodedText(root: PsiElement): List<PsiElement> =
    PsiTreeUtil.collectElementsOfType(root, KtStringTemplateExpression::class.java)
        .filter { it.entries.isNotEmpty() && isShown(it) }

private fun isShown(text: KtStringTemplateExpression): Boolean {
    var isValue = true
    var isCompared = false
    var part: PsiElement = text
    while (true) {
        val holder = part.parent ?: return false
        val call = (holder as? KtCallExpression)?.calleeExpression?.text
        when {
            call == "testTag" -> return false
            call in textCalls -> return !isCompared
            isValue && shownName(holder, part) in shownNames -> return true
            call != null -> isValue = false
            isCondition(holder, part) -> {
                isValue = false
                isCompared = true
            }
        }
        part = holder
    }
}

private fun shownName(holder: PsiElement, value: PsiElement): String? = when (holder) {
    is KtValueArgument -> holder.getArgumentName()?.asName?.asString()
    is KtProperty -> holder.name.takeIf { holder.initializer === value }
    is KtParameter -> holder.name.takeIf { holder.defaultValue === value }
    is KtBinaryExpression -> assignedName(holder).takeIf { holder.operationToken == KtTokens.EQ }
    else -> null
}

private fun assignedName(assignment: KtBinaryExpression): String? =
    (assignment.left?.let { PsiTreeUtil.getDeepestLast(it) }?.parent as? KtNameReferenceExpression)?.getReferencedName()

private fun isCondition(holder: PsiElement, part: PsiElement): Boolean = when (holder) {
    is KtIfExpression -> holder.condition?.parent === part
    is KtWhenExpression -> holder.subjectExpression === part
    is KtWhenCondition -> true
    is KtBinaryExpression -> holder.operationToken in comparisons
    else -> false
}
