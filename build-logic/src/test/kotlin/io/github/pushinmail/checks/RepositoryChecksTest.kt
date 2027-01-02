package io.github.pushinmail.checks

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RepositoryChecksTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val quotes = "\"\"\""
    private val parser = SourceParser()

    @After
    fun closeParser() = parser.close()

    private fun parsedCommentLines(path: String, text: String) = parser.parse(path, text).commentLines()

    private fun hardcodedLines(text: String) = parser.parse("A.kt", "fun screen() {\n$text\n}").hardcodedTextLines()

    @Test
    fun `finds kotlin comments but not comment markers inside strings`() {
        assertEquals(listOf(1), parsedCommentLines("A.kt", "val a = 1 // note"))
        assertEquals(listOf(2), parsedCommentLines("A.kt", "val a = 1\n/* block\n */ val b = 2"))
        assertEquals(emptyList<Int>(), parsedCommentLines("A.kt", "val url = \"https://example.com\""))
        assertEquals(emptyList<Int>(), parsedCommentLines("A.kt", "val url = ${quotes}https://example.com \"/*\"$quotes"))
        assertEquals(emptyList<Int>(), parsedCommentLines("A.kt", "val slash = '\"'; val b = \"//\""))
    }

    @Test
    fun `finds comments after and inside string templates`() {
        assertEquals(listOf(1), parsedCommentLines("A.kt", "val a = \"\${if (x) { \"}\" } else \"//\"}\" // note"))
        assertEquals(listOf(2), parsedCommentLines("A.kt", "val a = \"\${\n/* hidden */ x}\""))
        assertEquals(listOf(2), parsedCommentLines("A.kt", "fun `doesn't crash`() {\n // note\n}"))
        assertEquals(listOf(1), parsedCommentLines("A.kt", "val a = $quotes{\"$quotes\" // note"))
    }

    @Test
    fun `follows java string rules in java files`() {
        val textBlock = "String s = $quotes\n foo \\$quotes\n bar $quotes;\n// note"
        assertEquals(listOf(4), parsedCommentLines("A.java", textBlock))
        assertEquals(emptyList<Int>(), parsedCommentLines("A.java", "String s = \"\${ // text\";"))
    }

    @Test
    fun `allows only a first-line shebang`() {
        assertEquals(emptyList<Int>(), findCommentLines("a.sh", "#!/bin/sh\necho \"# text\""))
        assertEquals(listOf(2), findCommentLines("a.sh", "#!/bin/sh\n#!/bin/sh"))
        assertEquals(listOf(1), findCommentLines("a.yml", "#!/bin/sh"))
        assertEquals(listOf(1), parsedCommentLines("a.kt", "#!/bin/sh // note"))
        assertEquals(listOf(1), findCommentLines("a.yml", "key: value # note"))
        assertEquals(listOf(1), findCommentLines("a.yml", "msg: \"12\\\" TV\" # note"))
        assertEquals(listOf(1), findCommentLines("a.yml", "title: don't panic # note"))
        assertEquals(listOf(1), findCommentLines("a.properties", " ! note"))
        assertEquals(emptyList<Int>(), findCommentLines("a.yml", "color: a#b"))
        assertEquals(listOf(2), findCommentLines("a.xml", "<a>\n<!-- note --></a>"))
    }

    @Test
    fun `checks relative links and anchors`() {
        val other = "# One Thing\n## One Thing\n## `code` & more"
        fun problems(markdown: String) = findBrokenLinks("docs/a.md", markdown) {
            if (it == "b.md") RepositoryPath.Markdown(other) else RepositoryPath.Missing
        }
        assertEquals(emptyList<String>(), problems("[x](../b.md#one-thing) [y](../b.md#one-thing-1) [z](../b.md#code--more)"))
        assertEquals(emptyList<String>(), problems("[x](https://example.com/a) `[y](missing.md)`\n```\n[z](missing.md)\n```"))
        assertEquals(1, problems("[x](../b.md#absent)").size)
        assertEquals(1, problems("[x](c.md)").size)
    }

    @Test
    fun `rejects malformed json and yaml`() {
        assertNull(findDataSyntaxError("a.json", "{\"a\": [1]}"))
        assertNotNull(findDataSyntaxError("a.json", "{\"a\": [1}"))
        assertNotNull(findDataSyntaxError("a.json", "{\"a\": 1,}"))
        assertNotNull(findDataSyntaxError("a.json", ""))
        assertNotNull(findDataSyntaxError("a.json", "{} trailing"))
        assertNotNull(findDataSyntaxError("a.json", "{\"a\": 1, \"a\": 2}"))
        assertNotNull(findDataSyntaxError("a.yml", "a: 1\na: 2"))
        assertNull(findDataSyntaxError("a.yml", "a:\n  - 1"))
        assertNotNull(findDataSyntaxError("a.yml", "a: [1"))
    }

    @Test
    fun `reads nested comments and raw text blocks the way the compiler does`() {
        assertEquals(listOf(1), parsedCommentLines("A.kt", "/* a /* b */ val hidden = 1 */"))
        assertEquals(listOf(1, 3), parsedCommentLines("A.kt", "/** doc */\r\nval a = 1\r\nval b = 2 // note"))
        assertEquals(emptyList<Int>(), parsedCommentLines("A.kt", "#!/usr/bin/env kotlin\nval a = 1"))
        assertEquals(listOf(1), parser.parse("A.kt", "fun broken( {").syntaxErrorLines())
        assertEquals(emptyList<Int>(), parser.parse("build.gradle.kts", "plugins { id(\"a\") }\nval a = 1").syntaxErrorLines())
    }

    @Test
    fun `rejects hardcoded compose text`() {
        listOf(
            "Text(\"Hello\")",
            "Text(text = \"Hello\")",
            "Icon(contentDescription = \"Close\")",
            "Text(text = ${quotes}Hello$quotes)",
            "Text(modifier = Modifier, \"Hello\")",
            "Text(if (ok) \"Yes\" else \"No\")",
            "Text(buildAnnotatedString { append(\"Hi\") })",
            "Text(text = label, modifier = Modifier.testTag(\"a\"), suffix = \"(\")",
            "Icon(contentDescription = if (ok) \"Close\" else null)",
            "Icon(contentDescription = when { ok -> \"Close\" else -> null })",
            "Modifier.semantics { contentDescription = \"Close\" }",
            "Modifier.semantics { this.stateDescription = \"On\" }",
            "val title = \"Hello\"",
            "fun Heading(title: String = \"Hello\") = Unit"
        ).forEach { assertEquals(it, listOf(2), hardcodedLines(it)) }
        assertEquals(listOf(3, 4), hardcodedLines("Text(\n\"Hello\" +\n\"World\")"))
    }

    @Test
    fun `allows resources, tags and text nobody sees`() {
        listOf(
            "Text(stringResource(R.string.a), Modifier.testTag(\"a\"))",
            "Text(stringResource(R.string.hello))",
            "Text(stringResource(R.string.a), Modifier.testTag(tag = \"row_${'$'}{id(\")\")}\"))",
            "Icon(contentDescription = \"\")",
            "Icon(contentDescription = labelFor(\"key\"))",
            "Icon(contentDescription = if (kind == \"mail\") a else b)",
            "Text(if (kind == \"mail\") a else b)",
            "Icon(contentDescription = when (kind) { \"mail\" -> a else -> b })",
            "val example = \"Text(1)\"",
            "val subtitle = \"Hello\""
        ).forEach { assertEquals(it, emptyList<Int>(), hardcodedLines(it)) }
    }

    @Test
    fun `checks whole files including packages named build but not links that leave the repository`() {
        val root = temporaryFolder.newFolder("repo")
        temporaryFolder.newFile("outside.md").writeText("# Outside")
        val leak = root.resolve("app/src/main/kotlin/build/Leak.kt").apply { parentFile.mkdirs() }
        leak.writeText("// note\nval a = Text(\"Hi\")")
        val leavingLinks = listOf(
            "[a](../outside.md)", "[b](../../README.md)", "[c](..\\outside.md)", "[d](..%5Coutside.md)", "[e](../repo-other/a.md)"
        )
        val readme = root.resolve("README.md").apply { writeText(leavingLinks.joinToString(" ")) }
        val broken = root.resolve("core-domain/src/main/kotlin/Broken.kt").apply { parentFile.mkdirs() }
        broken.writeText("val = 1")
        assertEquals(8, findRepositoryProblems(root, listOf(leak, readme, broken)).size)
    }

    @Test
    fun `recognizes proprietary groups and foss classpaths`() {
        assertTrue(isProprietaryGroup("com.google.firebase"))
        assertTrue(isProprietaryGroup("com.google.android.gms"))
        assertFalse(isProprietaryGroup("com.google.android.material"))
        assertTrue(isFossClasspath("fossReleaseRuntimeClasspath"))
        assertTrue(isFossClasspath("releaseCompileClasspath"))
        assertFalse(isFossClasspath("gmsReleaseRuntimeClasspath"))
    }
}
