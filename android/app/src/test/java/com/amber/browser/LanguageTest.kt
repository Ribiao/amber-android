package com.amber.browser

import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test
import org.junit.rules.ExternalResource
import org.w3c.dom.Element

// Host-side JVM tests have no Android Resources. Use the real translations
// so assertions on diagnostic wording still exercise the packaged strings.
private fun strings(folder: String): Map<Int, String> {
    val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(File("src/main/res/$folder/strings.xml"))
    val entries = xml.getElementsByTagName("string")
    return (0 until entries.length).associate { index ->
        val entry = entries.item(index) as Element
        val id = R.string::class.java.getField(entry.getAttribute("name")).getInt(null)
        id to entry.textContent.removeSurrounding("\"").replace("\\n", "\n")
    }.also { check(it.size == entries.length) }
}

class ChineseResources : ExternalResource() {
    private val original = AppLanguage.lookup
    override fun before() { AppLanguage.lookup = strings("values-zh")::getValue }
    override fun after() { AppLanguage.lookup = original }
}

class LanguageTest {
    @Test fun honorsPreferenceOrderWithEnglishFallback() {
        fun resolve(vararg locales: Locale) = Language.resolve(Language.SYSTEM, locales.toList())
        assertEquals(Locale.ENGLISH, resolve(Locale.FRENCH))
        assertEquals(Locale.SIMPLIFIED_CHINESE, resolve(Locale.JAPANESE, Locale.CHINA, Locale.US))
        assertEquals(Locale.ENGLISH, resolve(Locale.UK, Locale.CHINA))
        assertEquals(Locale.SIMPLIFIED_CHINESE, Language.resolve(Language.CHINESE, listOf(Locale.US)))
        assertEquals(Locale.ENGLISH, Language.resolve(Language.ENGLISH, listOf(Locale.CHINA)))
        Language.entries.forEach { assertEquals(it, Language.fromTag(it.tag)) }
    }

    @Test fun bothLanguagesHaveMatchingFormatArguments() {
        val en = strings("values")
        val zh = strings("values-zh")
        assertEquals(en.keys, zh.keys)
        val argument = Regex("%[0-9]+[$]s")
        fun placeholders(pattern: String) = argument.findAll(pattern).map { it.value }.sorted().toList()
        en.forEach { (id, text) ->
            val translation = zh.getValue(id)
            assertTrue(text.isNotBlank() && translation.isNotBlank())
            assertEquals(text, placeholders(text), placeholders(translation))
            for (pattern in listOf(text, translation)) String.format(Locale.ROOT, pattern, "A", "B")
        }
        assertEquals("Downloading · 72%", String.format(en.getValue(R.string.progress), 72))
        assertEquals("后台下载 72%", String.format(zh.getValue(R.string.progress), 72))
    }
}
