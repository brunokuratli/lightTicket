package com.lightticket.sbb.billett

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DatumTest {
    private val heute = LocalDate.of(2026, 12, 16) // a Wednesday

    @Test
    fun `reads the ways a date is typed`() {
        assertEquals(LocalDate.of(2026, 12, 18), Datum.lies("2026-12-18", heute))
        assertEquals(LocalDate.of(2026, 12, 18), Datum.lies(" 18.12.2026 ", heute))
        assertEquals(LocalDate.of(2026, 12, 18), Datum.lies("18.12.26", heute))
        assertEquals(LocalDate.of(2026, 12, 18), Datum.lies("18.12.", heute))
        assertEquals(LocalDate.of(2026, 12, 16), Datum.lies("16.12.", heute))
        assertEquals(LocalDate.of(2027, 1, 3), Datum.lies("3.1.", heute))
    }

    @Test
    fun `what is not a date is null`() {
        assertNull(Datum.lies("", heute))
        assertNull(Datum.lies("morgen", heute))
        assertNull(Datum.lies("31.02.2027", heute))
        assertNull(Datum.lies("2026-13-01", heute))
        assertNull(Datum.ausDatei("18.12.2026"))
        assertNull(Datum.ausDatei(null))
        assertEquals(LocalDate.of(2026, 12, 18), Datum.ausDatei("2026-12-18"))
    }

    @Test
    fun `shows weekday and distance`() {
        assertEquals("Mi 16.12.2026", Datum.zeige(heute))
        assertEquals("So 03.01.2027", Datum.zeige(LocalDate.of(2027, 1, 3)))
        assertEquals("16.12.2026", Datum.eingabe(heute))
        assertEquals(heute, Datum.lies(Datum.eingabe(heute), heute.plusDays(40)))
        assertEquals("heute", Datum.abstand(heute, heute))
        assertEquals("morgen", Datum.abstand(heute.plusDays(1), heute))
        assertEquals("in 5 Tagen", Datum.abstand(heute.plusDays(5), heute))
        assertEquals("gestern", Datum.abstand(heute.minusDays(1), heute))
        assertEquals("vor 3 Tagen", Datum.abstand(heute.minusDays(3), heute))
    }
}
