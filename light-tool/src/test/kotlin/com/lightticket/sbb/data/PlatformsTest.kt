package com.lightticket.sbb.data

import kotlin.test.Test
import kotlin.test.assertEquals

/** Same cases as `platInfo` in the PWA (app.js). */
class PlatformsTest {
    @Test
    fun prognosisPlatformWinsOverPlanInTheHead() {
        // head of a connection: planned 6, prognosis 7 → «! ab Gleis 7»
        assertEquals("7" to true, Platforms.of("6", "7"))
    }

    @Test
    fun plannedPlatformWithoutPrognosis() {
        assertEquals("6" to false, Platforms.of("6", ""))
    }

    @Test
    fun samePrognosisIsNoChange() {
        assertEquals("6" to false, Platforms.of("6", "6"))
    }

    @Test
    fun exclamationMarkOnPlannedPlatformIsAChange() {
        // the source marks a changed platform with «!» at the planned one
        assertEquals("7" to true, Platforms.of("7!", ""))
        assertEquals("7" to true, Platforms.of("7!", "7"))
        assertEquals("C" to true, Platforms.of("B!", "C"))
    }

    @Test
    fun exclamationMarkOnPrognosisIsCleaned() {
        assertEquals("7" to true, Platforms.of("6", "7!"))
    }

    @Test
    fun prognosisWithoutPlanCountsAsChangeLikeThePwa() {
        assertEquals("4" to true, Platforms.of("", "4"))
    }

    @Test
    fun nothingKnown() {
        assertEquals("" to false, Platforms.of("", ""))
        assertEquals("" to false, Platforms.of("!", ""))
    }
}
