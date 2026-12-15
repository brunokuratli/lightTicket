package com.lightticket.sbb.billett

/**
 * «Wie komme ich zu einem Billett?»: the ways that work with a Light Phone,
 * sorted by the situation the traveller is in. Plain text, shown by the
 * Tickets tab. State of December 2026 (sources: docs/BILLETT-SCHLEUSE.md).
 */
object Wegweiser {
    class Lage(val titel: String, val schritte: List<String>, val hinweis: String = "")

    const val STAND = "Stand Dezember 2026. Angebote der Bahnen können sich ändern."

    val lagen: List<Lage> = listOf(
        Lage(
            "Du stehst am Bahnhof",
            listOf(
                "Am SBB-Billettautomaten kaufen und «auf SwissPass laden» wählen.",
                "Bei der Kontrolle zeigst du nur die SwissPass-Karte. Das Telefon brauchst du nicht.",
            ),
            "Das geladene Billett siehst du selbst nirgends. Nimm die Quittung mit.",
        ),
        Lage(
            "Du planst zu Hause",
            listOf(
                "Am Computer kaufen und das Billett als PDF sichern.",
                "Im Browser perron.okura.ch/s öffnen und das PDF wählen.",
                "Hier «Billett holen» tippen und den Code scannen.",
            ),
            "Ohne Internet am Telefon geht es auch: Tool Manager im selben WLAN, Ordner «Billette».",
        ),
        Lage(
            "Du bist unterwegs und jemand hilft dir",
            listOf(
                "Die Person kauft das Billett auf deinen Namen und öffnet perron.okura.ch/s.",
                "Sie schickt dir den Code per SMS oder liest ihn am Telefon vor.",
                "Hier «Billett holen» tippen und den Code eingeben.",
            ),
            "Mit der ZVV-App oder öV Plus kann sie ein Billett auch direkt auf deinen SwissPass laden. Dann genügt die Karte.",
        ),
        Lage(
            "Bei der Kontrolle",
            listOf(
                "Billett unter «Heute» öffnen und den Bildschirm hell stellen.",
                "Ausweis oder SwissPass bereithalten: Das Billett gilt nur mit der Person, auf die es lautet.",
                "Liest das Gerät den Code nicht, «Ganze Seite» zeigen.",
            ),
        ),
    )
}
