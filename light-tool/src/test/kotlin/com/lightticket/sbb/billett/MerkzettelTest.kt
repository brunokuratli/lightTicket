package com.lightticket.sbb.billett

import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MerkzettelTest {
    private val heute = LocalDate.of(2026, 12, 16)
    private val root: File = Files.createTempDirectory("merk").toFile()

    @AfterTest
    fun cleanup() { root.deleteRecursively() }

    @Test
    fun `one line says what is on the card and until when`() {
        assertEquals("Halbtax, gültig bis Mi 31.03.2027", Merkzettel("Halbtax", LocalDate.of(2027, 3, 31)).zeile(heute))
        assertEquals("Halbtax", Merkzettel("Halbtax").zeile(heute))
        assertEquals("SwissPass, gültig bis Mi 31.03.2027", Merkzettel("", LocalDate.of(2027, 3, 31)).zeile(heute))
    }

    @Test
    fun `warns thirty days before the end and after it`() {
        val bald = Merkzettel("GA", heute.plusDays(12))
        assertTrue(bald.warnt(heute))
        assertEquals("GA, läuft in 12 Tagen ab (Mo 28.12.2026)", bald.zeile(heute))
        assertEquals("GA, läuft heute ab", Merkzettel("GA", heute).zeile(heute))
        assertEquals("GA, abgelaufen seit Di 15.12.2026", Merkzettel("GA", heute.minusDays(1)).zeile(heute))
        assertTrue(Merkzettel("GA", heute.minusDays(1)).warnt(heute))
        assertFalse(Merkzettel("GA", heute.plusDays(31)).warnt(heute))
        assertFalse(Merkzettel("GA").warnt(heute))
    }

    @Test
    fun `is kept in a small text file and removed when emptied`() {
        val ablage = MerkzettelAblage(root)
        assertTrue(ablage.lies().leer)
        val m = Merkzettel("Halbtax", LocalDate.of(2027, 3, 31), "Karte im Portemonnaie")
        ablage.schreib(m)
        assertEquals(m, MerkzettelAblage(root).lies())
        ablage.schreib(Merkzettel("Halbtax\nbis=1999-01-01"))
        assertEquals(Merkzettel("Halbtax bis=1999-01-01"), ablage.lies())
        ablage.schreib(Merkzettel())
        assertTrue(ablage.lies().leer)
        assertFalse(File(root, "billette/merkzettel.txt").exists())
    }
}
