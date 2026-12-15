package com.lightticket.sbb.billett

import com.lightticket.sbb.ticket.FileKind
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RegalTest {
    private val heute = LocalDate.of(2026, 12, 16)

    private fun b(titel: String, von: LocalDate?, bis: LocalDate? = von, geaendert: Long = 0) =
        Billett(Quelle.SCHLEUSE, "$titel.pdf", FileKind.PDF, titel, von, bis, geaendert)

    @Test
    fun `sorts into today, coming, without day and past`() {
        val regal = Regal.ordne(
            listOf(
                b("vorbei", heute.minusDays(2)),
                b("spaeter", heute.plusDays(9)),
                b("ohne-alt", null, geaendert = 1),
                b("heute", heute),
                b("bald", heute.plusDays(1)),
                b("mehrtag", heute.minusDays(1), heute.plusDays(1)),
                b("ohne-neu", null, geaendert = 2),
                b("laenger-vorbei", heute.minusDays(30)),
            ),
            heute,
        )
        assertEquals(listOf("heute", "mehrtag"), regal.heute.map { it.titel })
        assertEquals(listOf("bald", "spaeter"), regal.kommend.map { it.titel })
        assertEquals(listOf("ohne-neu", "ohne-alt"), regal.ohneTag.map { it.titel })
        assertEquals(listOf("vorbei", "laenger-vorbei"), regal.vorbei.map { it.titel })
        assertTrue(Regal.ordne(emptyList(), heute).leer)
    }

    @Test
    fun `a ticket is valid on its last day and gone the day after`() {
        val t = b("x", heute.minusDays(3), heute)
        assertEquals(Lage.HEUTE, Regal.lage(t, heute))
        assertEquals(Lage.VORBEI, Regal.lage(t, heute.plusDays(1)))
        assertEquals(Lage.KOMMT, Regal.lage(t, heute.minusDays(4)))
        assertEquals(Lage.OHNE_TAG, Regal.lage(b("y", null), heute))
    }

    @Test
    fun `says in one line when a ticket is valid`() {
        assertEquals("Heute gültig", Regal.gueltig(b("a", heute), heute))
        assertEquals("Heute gültig (bis Fr 18.12.2026)", Regal.gueltig(b("a", heute, heute.plusDays(2)), heute))
        assertEquals("Gültig Do 17.12.2026 (morgen)", Regal.gueltig(b("a", heute.plusDays(1)), heute))
        assertEquals("Gültig 24.12. bis Sa 26.12.2026 (in 8 Tagen)", Regal.gueltig(b("a", heute.plusDays(8), heute.plusDays(10)), heute))
        assertEquals("Abgelaufen (Mo 14.12.2026)", Regal.gueltig(b("a", heute.minusDays(2)), heute))
        assertEquals("Reisetag fehlt", Regal.gueltig(b("a", null), heute))
    }
}
