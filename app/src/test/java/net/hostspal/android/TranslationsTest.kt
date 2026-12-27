package net.hostspal.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Every language has all texts with the same placeholders. */
class TranslationsTest {
    private val res = File("src/main/res")
    private val placeholder = Regex("%(\\d+\\$)?[a-z%]")

    private fun texts(dir: File): Map<String, Set<String>> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(dir, "strings.xml"))
        val out = LinkedHashMap<String, Set<String>>()
        fun used(e: Element) = placeholder.findAll(e.textContent).map { it.value }.toSortedSet()
        val strings = doc.getElementsByTagName("string")
        for (i in 0 until strings.length) (strings.item(i) as Element).let {
            assertTrue("$dir: ${it.getAttribute("name")} is empty", it.textContent.isNotBlank())
            assertTrue("$dir: ${it.getAttribute("name")} has an unescaped apostrophe", !Regex("(?<!\\\\)'").containsMatchIn(it.textContent))
            if (it.getAttribute("translatable") != "false") out[it.getAttribute("name")] = used(it)
        }
        val plurals = doc.getElementsByTagName("plurals")
        for (i in 0 until plurals.length) (plurals.item(i) as Element).let { p ->
            val items = p.getElementsByTagName("item")
            val all = (0 until items.length).map { items.item(it) as Element }
            assertTrue("$dir: ${p.getAttribute("name")} needs 'other'", all.any { it.getAttribute("quantity") == "other" })
            assertEquals("$dir: ${p.getAttribute("name")}", 1, all.map(::used).toSet().size)
            out["plurals/" + p.getAttribute("name")] = used(all[0])
        }
        return out
    }

    @Test fun allLanguagesAreComplete() {
        val english = texts(File(res, "values"))
        val others = res.listFiles()!!.filter { it.name.startsWith("values-") && File(it, "strings.xml").exists() }
        assertTrue("languages found: ${others.size}", others.size >= 7)
        for (dir in others) assertEquals(dir.name, english.toSortedMap(), texts(dir).toSortedMap())
    }
}
