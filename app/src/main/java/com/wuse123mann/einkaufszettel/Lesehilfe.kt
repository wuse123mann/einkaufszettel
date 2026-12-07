package com.wuse123mann.einkaufszettel

import android.graphics.Bitmap

/**
 * Zusatzwissen für die KI beim Lesen der Handschrift:
 * - [wortschatz]: Artikel, die in diesem Haushalt oft auf der Liste stehen (häufigste zuerst)
 * - [korrekturen]: früher falsch gelesen → vom Nutzer korrigiert (klein geschrieben → richtig)
 * - [genau]: Lesemodus „Genau“ (KI darf nachdenken, beide Dienste werden abgeglichen)
 */
data class Lesekontext(
    val wortschatz: List<String> = emptyList(),
    val korrekturen: Map<String, String> = emptyMap(),
    val genau: Boolean = false,
)

/** Typische österreichische Wörter auf Einkaufszetteln – hilft bei schwer lesbaren Einträgen. */
val OESTERREICHISCHE_WOERTER = listOf(
    "Erdäpfel", "Paradeiser", "Topfen", "Obers", "Schlagobers", "Sauerrahm", "Germ", "Semmeln",
    "Kaisersemmeln", "Kipferl", "Gebäck", "Faschiertes", "Hendl", "Leberkäse", "Extrawurst",
    "Frankfurter", "Karfiol", "Kren", "Marillen", "Zwetschken", "Fisolen", "Vogerlsalat",
    "Häuptelsalat", "Melanzani", "Kohlsprossen", "Karotten", "Powidl", "Kristallzucker",
    "Staubzucker", "Mehl glatt", "Mehl griffig", "Polenta", "Grieß", "Brösel", "Essiggurkerl",
    "Schwammerl", "Mineralwasser", "Klopapier", "Küchenrolle", "Geschirrspültabs",
)

/** Korrekturen aus früheren Scans auf das neue Ergebnis anwenden. */
fun korrekturenAnwenden(liste: List<Erkannt>, korrekturen: Map<String, String>): List<Erkannt> =
    if (korrekturen.isEmpty()) liste else liste.map { e ->
        val richtig = korrekturen[e.name.trim().lowercase()]
        if (richtig != null && richtig != e.name) e.copy(name = richtig, kat = guessKatOder(e.kat, richtig)) else e
    }

private fun guessKatOder(alt: String, name: String): String {
    val g = guessKat(name)
    return if (g == SONSTIGES) alt else g
}

/**
 * Zwei Lesungen desselben Zettels zusammenführen (Modus „Genau“).
 * [a] hat Vorrang bei der Schreibweise. Was nur einer der beiden gelesen hat oder unterschiedlich
 * geschrieben wurde, wird als unsicher markiert, damit man es in der Prüfansicht kontrolliert.
 */
fun zusammenfuehren(a: List<Erkannt>, b: List<Erkannt>): List<Erkannt> {
    if (a.isEmpty()) return b.map { it.copy(unsicher = true) }
    if (b.isEmpty()) return a.map { it.copy(unsicher = true) }
    val rest = b.toMutableList()
    val out = ArrayList<Erkannt>()
    for (x in a) {
        val treffer = rest.maxByOrNull { aehnlichkeit(x.name, it.name) }
        if (treffer != null && aehnlichkeit(x.name, treffer.name) >= 0.72) {
            rest.remove(treffer)
            val gleich = normalisiert(x.name) == normalisiert(treffer.name)
            out += x.copy(
                unsicher = x.unsicher || treffer.unsicher || !gleich,
                menge = x.menge.ifBlank { treffer.menge },
            )
        } else {
            out += x.copy(unsicher = true)
        }
    }
    rest.forEach { out += it.copy(unsicher = true) }
    return out
}

private fun normalisiert(s: String): String =
    s.lowercase().replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
        .replace(Regex("[^a-z0-9]"), "")

/** 1 = gleich, 0 = völlig verschieden (Levenshtein, auf die Länge bezogen). */
fun aehnlichkeit(a: String, b: String): Double {
    val x = normalisiert(a)
    val y = normalisiert(b)
    if (x.isEmpty() && y.isEmpty()) return 1.0
    if (x.isEmpty() || y.isEmpty()) return 0.0
    var vorher = IntArray(y.length + 1) { it }
    var jetzt = IntArray(y.length + 1)
    for (i in 1..x.length) {
        jetzt[0] = i
        for (j in 1..y.length) {
            val kosten = if (x[i - 1] == y[j - 1]) 0 else 1
            jetzt[j] = minOf(vorher[j] + 1, jetzt[j - 1] + 1, vorher[j - 1] + kosten)
        }
        val t = vorher; vorher = jetzt; jetzt = t
    }
    return 1.0 - vorher[y.length].toDouble() / maxOf(x.length, y.length)
}

/** Bild für eine Anfrage verkleinern (längste Seite höchstens [max] px). */
fun verkleinert(bmp: Bitmap, max: Int): Bitmap {
    val l = maxOf(bmp.width, bmp.height)
    if (l <= max) return bmp
    val f = max.toFloat() / l
    return Bitmap.createScaledBitmap(bmp, (bmp.width * f).toInt().coerceAtLeast(1), (bmp.height * f).toInt().coerceAtLeast(1), true)
}
