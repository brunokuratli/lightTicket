package com.lightticket.sbb.billett

/**
 * «name=value» lines, the tiny text format of the ticket sidecar files and of
 * the Merkzettel (and of the parcel header). No JSON, so everything that
 * reads or writes it runs in unit tests without Android.
 */
object Zeilen {
    fun lies(text: String): Map<String, String> =
        text.lineSequence().mapNotNull { z ->
            val i = z.indexOf('=')
            if (i > 0) z.substring(0, i) to z.substring(i + 1) else null
        }.toMap()

    fun schreib(werte: Map<String, String?>): String =
        werte.entries.filter { !it.value.isNullOrBlank() }
            .joinToString("") { "${it.key}=${sauber(it.value!!)}\n" }

    /** One line, no control characters, at most 200 characters. */
    fun sauber(wert: String): String =
        wert.replace(Regex("""[\u0000-\u001f\u007f]+"""), " ").trim().take(200)
}
