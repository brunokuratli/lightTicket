package com.lightticket.sbb.schleuse

/**
 * The pickup code of the Billett-Schleuse: 16 characters, 80 random bits,
 * Crockford alphabet (no I, L, O, U) so it can be read out on the phone and
 * typed on the Light Phone. Shown in groups of four: K7QM-2R9D-XA4T-HP3W.
 *
 * Same rules as the web page (schleuse/public/s/lib/code.js).
 */
object Abholcode {
    const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    const val LAENGE = 16

    /** Upper case, O → 0, I and L → 1, everything that is not a code character dropped. */
    private fun zeichen(eingabe: String): String = buildString {
        for (c in eingabe.uppercase()) {
            val z = when (c) {
                'O' -> '0'
                'I', 'L' -> '1'
                else -> c
            }
            if (z in ALPHABET) append(z)
        }
    }

    /**
     * The code in a typed text or in a scanned pickup slip (an address ending
     * in «#CODE»: only the part after the last «#» counts). Null if it is not
     * a complete, valid code; a wrong character is never silently dropped.
     */
    fun lese(eingabe: String): String? {
        val roh = eingabe.substringAfterLast('#').filterNot { it.isWhitespace() || it in "-_." }
        val code = zeichen(roh)
        return if (code.length == LAENGE && roh.length == LAENGE) code else null
    }

    /** K7QM2R9DXA4THP3W → K7QM-2R9D-XA4T-HP3W (also for a code still being typed). */
    fun zeige(code: String): String = code.chunked(4).joinToString("-")

    /** What the input field shows while typing: valid characters only, grouped, at most 16. */
    fun beimTippen(eingabe: String): String = zeige(zeichen(eingabe).take(LAENGE))
}
