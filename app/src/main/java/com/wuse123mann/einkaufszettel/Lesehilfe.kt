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
 * [a] hat Vorrang bei der Schreibweise. Paare werden über den korrigierten Namen UND den
 * wörtlich abgeschriebenen Text gefunden (so passen auch „Paradeiser“ und „Tomaten“ zusammen,
 * wenn beide dasselbe Wort auf dem Zettel gelesen haben). Was nur einer der beiden gelesen hat
 * oder unterschiedlich geschrieben wurde, wird als unsicher markiert.
 */
fun zusammenfuehren(a: List<Erkannt>, b: List<Erkannt>): List<Erkannt> {
    if (a.isEmpty()) return entdoppeln(b.map { it.copy(unsicher = true) })
    if (b.isEmpty()) return entdoppeln(a.map { it.copy(unsicher = true) })

    fun passt(x: Erkannt, y: Erkannt): Double {
        val n = aehnlichkeit(x.name, y.name)
        val g = if (x.gelesen.isNotBlank() && y.gelesen.isNotBlank()) aehnlichkeit(x.gelesen, y.gelesen) else 0.0
        return maxOf(n, g, if (gleicherStamm(x.name, y.name)) 1.0 else 0.0)
    }

    // Beste Paare zuerst vergeben (jedes Element höchstens einmal)
    val paare = ArrayList<Triple<Int, Int, Double>>()
    for (i in a.indices) for (j in b.indices) {
        val w = passt(a[i], b[j])
        if (w >= 0.6) paare += Triple(i, j, w)
    }
    paare.sortByDescending { it.third }
    val partnerVonA = HashMap<Int, Int>()
    val vergebenB = HashSet<Int>()
    for ((i, j, _) in paare) {
        if (i in partnerVonA || j in vergebenB) continue
        partnerVonA[i] = j
        vergebenB += j
    }

    val out = ArrayList<Erkannt>()
    for (i in a.indices) {
        val x = a[i]
        val j = partnerVonA[i]
        if (j == null) {
            out += x.copy(unsicher = true)
        } else {
            val y = b[j]
            val gleich = normalisiert(x.name) == normalisiert(y.name)
            out += x.copy(unsicher = x.unsicher || y.unsicher || !gleich, menge = x.menge.ifBlank { y.menge })
        }
    }
    // Was nur die zweite KI gesehen hat – aber nur, wenn es nicht doch ein schon vorhandener Eintrag ist
    for (j in b.indices) {
        if (j in vergebenB) continue
        val y = b[j]
        if (out.any { passt(it, y) >= 0.6 }) continue
        out += y.copy(unsicher = true)
    }
    return entdoppeln(out)
}

/**
 * Doppelte Einträge zusammenführen: gleicher Name, Einzahl/Mehrzahl („Apfel“/„Äpfel“,
 * „Zwiebel“/„Zwiebeln“) oder fast gleiche Schreibweise („Toplen“/„Topfen“).
 * Der erste Eintrag bleibt, fehlende Menge wird ergänzt, „unsicher“ bleibt erhalten.
 */
fun entdoppeln(liste: List<Erkannt>): List<Erkannt> {
    val out = ArrayList<Erkannt>()
    for (e in liste) {
        val i = out.indexOfFirst { gleicherEintrag(it.name, e.name) }
        if (i < 0) {
            out += e
        } else {
            val alt = out[i]
            out[i] = alt.copy(
                menge = alt.menge.ifBlank { e.menge },
                unsicher = alt.unsicher || e.unsicher,
                gelesen = alt.gelesen.ifBlank { e.gelesen },
            )
        }
    }
    return out
}

private fun gleicherEintrag(a: String, b: String): Boolean {
    if (normalisiert(a) == normalisiert(b)) return true
    if (gleicherStamm(a, b)) return true
    val kurz = minOf(normalisiert(a).length, normalisiert(b).length)
    return kurz >= 5 && aehnlichkeit(a, b) >= 0.8
}

/** Einzahl/Mehrzahl und Umlaute ignorieren: „Äpfel“ = „Apfel“, „Zwiebeln“ = „Zwiebel“. */
private fun gleicherStamm(a: String, b: String): Boolean {
    fun stamm(s: String): String {
        var t = normalisiert(s).replace("ae", "a").replace("oe", "o").replace("ue", "u")
        for (endung in listOf("en", "n", "e", "s")) {
            if (t.length > 4 && t.endsWith(endung)) { t = t.dropLast(endung.length); break }
        }
        return t
    }
    val x = stamm(a)
    return x.length >= 3 && x == stamm(b)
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
