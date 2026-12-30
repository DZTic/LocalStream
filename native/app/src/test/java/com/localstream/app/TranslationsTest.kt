package com.localstream.app

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** Une clé ou un paramètre absent d'une langue ne se voit qu'à l'exécution, dans cette langue. */
class TranslationsTest {

    private val english = texts("values")
    private val french = texts("values-fr")

    @Test
    fun `both languages have the same texts`() {
        assertEquals(english.keys, french.keys + "app_name")
        assertTrue(english.size > 200)
    }

    @Test
    fun `both languages use the same arguments`() {
        val different = french.filter { (key, text) -> arguments(text) != arguments(english.getValue(key)) }.keys
        assertEquals(emptySet<String>(), different)
    }

    private fun arguments(texts: List<String>) =
        texts.map { ARGUMENT.findAll(it).map(MatchResult::value).toSortedSet() }.toSet()

    /** Une liste par clé : un seul texte, ou toutes les formes d'un pluriel. */
    private fun texts(folder: String): Map<String, List<String>> {
        val file = listOf("src/main/res", "app/src/main/res").map { File("$it/$folder/strings.xml") }.first(File::exists)
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
        val elements = (0 until root.childNodes.length).map(root.childNodes::item).filterIsInstance<Element>()
        return elements.associate { element ->
            val items = element.getElementsByTagName("item")
            val values = (0 until items.length).map { items.item(it).textContent }
            element.getAttribute("name") to values.ifEmpty { listOf(element.textContent) }
        }
    }

    private companion object {
        val ARGUMENT = Regex("%\\d+\\$[a-z]")
    }
}
