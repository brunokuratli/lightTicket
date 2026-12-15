package com.lightticket.sbb.billett

import com.lightticket.sbb.schleuse.Paket
import com.lightticket.sbb.ticket.FileKind
import com.lightticket.sbb.ticket.SharedTicket
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BillettAblageTest {
    private val root: File = Files.createTempDirectory("ablage").toFile()
    private val ablage = BillettAblage(root)
    private val pdf = "%PDF-1.4\nkuenstlich\n%%EOF\n".toByteArray()

    @AfterTest
    fun cleanup() { root.deleteRecursively() }

    private fun paket(vararg kopf: Pair<String, String>, inhalt: ByteArray = pdf) = Paket(mapOf(*kopf), inhalt)

    @Test
    fun `stores the original pdf with title and days`() {
        val b = assertNotNull(
            ablage.nimm(paket("name" to "Billett_ZH_BE.pdf", "strecke" to "Zürich HB – Bern", "von" to "2026-12-18", "bis" to "2026-12-19")),
        )
        assertEquals("Zürich HB – Bern", b.titel)
        assertEquals(LocalDate.of(2026, 12, 18), b.von)
        assertEquals(LocalDate.of(2026, 12, 19), b.bis)
        assertContentEquals(pdf, assertNotNull(ablage.datei(b)).readBytes())

        val wieder = ablage.liste().single()
        assertEquals(b.copy(geaendert = wieder.geaendert), wieder)
        assertEquals(Quelle.SCHLEUSE, wieder.quelle)
    }

    @Test
    fun `title falls back to the file name, days may be missing`() {
        val b = assertNotNull(ablage.nimm(paket("name" to "Billett_Zuerich_Bern.pdf")))
        assertEquals("Billett Zuerich Bern", b.titel)
        assertNull(b.von)
        assertNull(b.bis)
        assertEquals("Billett", assertNotNull(ablage.nimm(paket())).titel)
    }

    @Test
    fun `an end before the start is ignored`() {
        val b = assertNotNull(ablage.nimm(paket("strecke" to "x", "von" to "2026-12-18", "bis" to "2026-12-01")))
        assertEquals(b.von, b.bis)
    }

    @Test
    fun `what is not a pdf is refused and leaves nothing behind`() {
        assertNull(ablage.nimm(paket("strecke" to "x", inhalt = "<html>".toByteArray())))
        assertTrue(ablage.liste().isEmpty())
        assertTrue(File(root, "billette").listFiles().isNullOrEmpty())
    }

    @Test
    fun `the same title twice gives two tickets`() {
        val a = assertNotNull(ablage.nimm(paket("strecke" to "Zürich – Bern")))
        val b = assertNotNull(ablage.nimm(paket("strecke" to "Zürich – Bern")))
        assertTrue(a.datei != b.datei)
        assertEquals(2, ablage.liste().size)
    }

    @Test
    fun `a title cannot leave the folder`() {
        val b = assertNotNull(ablage.nimm(paket("strecke" to "../../etc/passwd")))
        assertEquals(File(root, "billette"), assertNotNull(ablage.datei(b)).parentFile)
        assertEquals("Billett", BillettAblage.sicher("../.."))
        assertEquals("a_b", BillettAblage.sicher("a/b"))
        assertNull(ablage.datei(b.copy(datei = "../merkzettel.txt")))
    }

    @Test
    fun `the travel day can be set later and survives a new listing`() {
        val b = assertNotNull(ablage.nimm(paket("strecke" to "Basel – Olten")))
        ablage.merkeTag(b, LocalDate.of(2026, 12, 20), null)
        val wieder = ablage.liste().single()
        assertEquals(LocalDate.of(2026, 12, 20), wieder.von)
        assertEquals(LocalDate.of(2026, 12, 20), wieder.bis)
        assertEquals("Basel – Olten", wieder.titel)
    }

    @Test
    fun `deleting removes pdf and note`() {
        val b = assertNotNull(ablage.nimm(paket("strecke" to "x", "von" to "2026-12-18")))
        ablage.loesche(b)
        assertTrue(ablage.liste().isEmpty())
        assertTrue(File(root, "billette").listFiles()!!.none { it.isFile })
    }

    @Test
    fun `tool manager uploads get their travel day from a note kept here`() {
        val shared = listOf(SharedTicket("Billett_Chur.pdf", FileKind.PDF, 5), SharedTicket("code.png", FileKind.IMAGE, 9))
        val ohne = ablage.ausComputer(shared)
        assertEquals(listOf("Billett Chur", "code"), ohne.map { it.titel })
        assertTrue(ohne.all { it.quelle == Quelle.COMPUTER && it.von == null })

        ablage.merkeTag(ohne[0], LocalDate.of(2026, 12, 24), LocalDate.of(2026, 12, 26))
        val mit = ablage.ausComputer(shared)
        assertEquals(LocalDate.of(2026, 12, 24), mit[0].von)
        assertEquals(LocalDate.of(2026, 12, 26), mit[0].bis)
        assertNull(mit[1].von)
        assertTrue(ablage.liste().isEmpty()) // the pdf itself stays with the Tool Manager

        // the upload is deleted in the Tool Manager: its note goes too
        ablage.raeumeAuf(listOf("code.png"))
        assertNull(ablage.ausComputer(shared)[0].von)
    }

    @Test
    fun `clean-up removes interrupted downloads only`() {
        val b = assertNotNull(ablage.nimm(paket("strecke" to "x")))
        File(root, "billette/.halb.teil").writeText("rest")
        ablage.raeumeAuf(null)
        assertEquals(listOf(b.datei), ablage.liste().map { it.datei })
        assertTrue(!File(root, "billette/.halb.teil").exists())
    }
}
