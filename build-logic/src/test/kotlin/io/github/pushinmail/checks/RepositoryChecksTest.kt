package io.github.pushinmail.checks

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

    @Test
    fun `finds kotlin comments but not comment markers inside strings`() {
        assertEquals(listOf(1), findCommentLines("A.kt", "val a = 1 // note"))
        assertEquals(listOf(2), findCommentLines("A.kt", "val a = 1\n/* block\n */ val b = 2"))
        assertEquals(emptyList<Int>(), findCommentLines("A.kt", "val url = \"https://example.com\""))
        assertEquals(emptyList<Int>(), findCommentLines("A.kt", "val url = ${quotes}https://example.com \"/*\"$quotes"))
        assertEquals(emptyList<Int>(), findCommentLines("A.kt", "val slash = '\"'; val b = \"//\""))
    }

    @Test
    fun `finds comments after and inside string templates`() {
        assertEquals(listOf(1), findCommentLines("A.kt", "val a = \"\${if (x) { \"}\" } else \"//\"}\" // note"))
        assertEquals(listOf(2), findCommentLines("A.kt", "val a = \"\${\n/* hidden */ x}\""))
        assertEquals(listOf(2), findCommentLines("A.kt", "fun `doesn't crash`() {\n // note\n}"))
        assertEquals(listOf(1), findCommentLines("A.kt", "val a = $quotes{\"$quotes\" // note"))
    }

    @Test
    fun `follows java string rules in java files`() {
        val textBlock = "String s = $quotes\n foo \\$quotes\n bar $quotes;\n// note"
        assertEquals(listOf(4), findCommentLines("A.java", textBlock))
        assertEquals(emptyList<Int>(), findCommentLines("A.java", "String s = \"\${ // text\";"))
    }

    @Test
    fun `allows only a first-line shebang`() {
        assertEquals(emptyList<Int>(), findCommentLines("a.sh", "#!/bin/sh\necho \"# text\""))
        assertEquals(listOf(2), findCommentLines("a.sh", "#!/bin/sh\n#!/bin/sh"))
        assertEquals(listOf(1), findCommentLines("a.yml", "#!/bin/sh"))
        assertEquals(listOf(1), findCommentLines("a.kt", "#!/bin/sh // note"))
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
    fun `rejects hardcoded compose text`() {
        assertEquals(1, findHardcodedComposeText("A.kt", "Text(\"Hello\")").size)
        assertEquals(2, findHardcodedComposeText("A.kt", "Text(\n    text = \"Hello\"\n)").size)
        assertEquals(1, findHardcodedComposeText("A.kt", "Icon(contentDescription = \"Close\")").size)
        listOf(
            "Text(text = ${quotes}Hello$quotes)",
            "Text(modifier = Modifier, \"Hello\")",
            "Text(if (ok) \"Yes\" else \"No\")",
            "Text(buildAnnotatedString { append(\"Hi\") })"
        ).forEach { assertEquals(it, 1, findHardcodedComposeText("A.kt", it).size) }
        assertEquals(0, findHardcodedComposeText("A.kt", "Text(stringResource(R.string.a), Modifier.testTag(\"a\"))").size)
        assertEquals(0, findHardcodedComposeText("A.kt", "Text(stringResource(R.string.hello))").size)
    }

    @Test
    fun `rejects platform APIs in the domain module`() {
        listOf(
            "val r = Runnable { }", "Runtime.getRuntime()", "Integer.parseInt(\"1\")", "pattern.format(1)",
            "import kotlin.concurrent.thread", "import kotlin.system.exitProcess",
            "import kotlin.concurrent.*", "import kotlin.io.path.*", "import kotlin.system.*", "import kotlin.jvm.*"
        ).forEach { assertFalse(it, findPlatformReferences("A.kt", it).isEmpty()) }
        listOf("import android.util.Log", "val x = java.time.Instant.now()", "\"%d\".format(1)", "@JvmStatic fun a() {}")
            .forEach { assertFalse(it, findPlatformReferences("A.kt", it).isEmpty()) }
        assertTrue(findPlatformReferences("A.kt", "import kotlinx.serialization.json.Json\nval javaScript = 1").isEmpty())
    }

    @Test
    fun `checks whole files including packages named build but not links that leave the repository`() {
        val root = temporaryFolder.newFolder("repo")
        temporaryFolder.newFile("outside.md").writeText("# Outside")
        val leak = root.resolve("app/src/main/kotlin/build/Leak.kt").apply { parentFile.mkdirs() }
        leak.writeText("// note\nText(\"Hi\")")
        val leavingLinks = listOf(
            "[a](../outside.md)", "[b](../../README.md)", "[c](..\\outside.md)", "[d](..%5Coutside.md)", "[e](../repo-other/a.md)"
        )
        val readme = root.resolve("README.md").apply { writeText(leavingLinks.joinToString(" ")) }
        val domain = root.resolve("core-domain/src/main/java/Leak.java").apply { parentFile.mkdirs() }
        domain.writeText("import java.io.File;")
        assertEquals(8, findRepositoryProblems(root, listOf(leak, readme, domain)).size)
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
