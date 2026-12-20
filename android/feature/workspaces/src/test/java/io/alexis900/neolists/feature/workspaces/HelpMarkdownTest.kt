package io.alexis900.neolists.feature.workspaces

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HelpMarkdownTest {
    @Test
    fun `keeps the intro paragraph before the first section`() {
        val doc = parseHelpDocument(
            """
            # Ayuda de NeoList

            La ayuda se actualiza desde el servidor sin reinstalar la aplicación.

            ## Fechas en lenguaje natural

            Escribe la fecha.

            - mañana 18:00
            """.trimIndent()
        )
        assertEquals("Ayuda de NeoList", doc.title)
        assertEquals(2, doc.sections.size)
        assertEquals("", doc.sections[0].title)
        val intro = doc.sections[0].blocks.single()
        assertTrue(intro is HelpBlock.Paragraph)
        assertEquals(
            "La ayuda se actualiza desde el servidor sin reinstalar la aplicación.",
            (intro as HelpBlock.Paragraph).text
        )
        assertEquals("Fechas en lenguaje natural", doc.sections[1].title)
        val block = doc.sections[1].blocks.last()
        assertTrue(block is HelpBlock.Bullet)
        assertEquals("mañana 18:00", (block as HelpBlock.Bullet).text)
    }
}
