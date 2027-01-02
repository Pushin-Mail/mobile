package io.github.pushinmail.mobile.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pushinmail.mobile.domain.jsRegexCases
import io.github.pushinmail.mobile.domain.matchesKeyword
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidRegexTest {
    @Test
    fun androidEngineMatchesEveryJavaScriptCase() {
        val wrong = jsRegexCases.filter { case ->
            val keyword = "/${case.pattern}/${case.flags.ifEmpty { "g" }}"
            (matchesKeyword(case.text, listOf(keyword)) != null) != case.expected
        }
        assertEquals(emptyList<String>(), wrong.map { it.name })
    }
}
