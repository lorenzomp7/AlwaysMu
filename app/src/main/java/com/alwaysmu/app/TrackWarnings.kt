package com.alwaysmu.app

import android.content.Context

/**
 * Contatore per app delle riprese diverse (Piano N° 22: altro brano o ripartito dall'inizio),
 * nel file `alwaysmu_diag` (chiave `track_warnings`). Formato a righe `AMTRK1|generazione`, poi
 * `pacchetto|conteggio`: solo pacchetti e numeri, mai titoli. Vale solo per la generazione
 * diagnostica corrente, così «Azzera metodi ricordati e registro» lo azzera senza toccare Prefs.
 * Codec puro e testato.
 */
object TrackWarningsCodec {
    const val HEADER = "AMTRK1"
    const val MAX_APPS = 32
    const val MAX_COUNT = 9_999

    fun parse(raw: String?, generation: Int): Map<String, Int> {
        val lines = raw?.takeIf { it.length <= 4_000 }?.split('\n') ?: return emptyMap()
        if (lines.first() != "$HEADER|$generation") return emptyMap()
        val out = LinkedHashMap<String, Int>()
        for (line in lines.drop(1)) {
            val f = line.split('|')
            if (f.size != 2 || !MethodStatsCodec.isValidPackage(f[0])) continue
            val n = f[1].toIntOrNull()?.takeIf { it in 1..MAX_COUNT } ?: continue
            out[f[0]] = n
        }
        return out.entries.toList().takeLast(MAX_APPS).associate { it.key to it.value }
    }

    fun write(counts: Map<String, Int>, generation: Int): String =
        (listOf("$HEADER|$generation") + counts.entries
            .filter { MethodStatsCodec.isValidPackage(it.key) && it.value in 1..MAX_COUNT }
            .toList().takeLast(MAX_APPS).map { "${it.key}|${it.value}" }).joinToString("\n")

    /** Un avviso in più per [pkg] (tetto [MAX_COUNT]); l'app torna in fondo all'elenco. */
    fun increment(counts: Map<String, Int>, pkg: String): Map<String, Int> {
        val n = ((counts[pkg] ?: 0) + 1).coerceAtMost(MAX_COUNT)
        return LinkedHashMap(counts).apply { remove(pkg); put(pkg, n) }
    }
}

/** Lettura e scrittura del contatore; ogni errore vale «nessun avviso». */
object TrackWarningsStore {
    const val KEY = "track_warnings"

    private fun diag(context: Context) =
        context.applicationContext.getSharedPreferences(Prefs.DIAG_NAME, Context.MODE_PRIVATE)

    fun count(context: Context, pkg: String): Int = try {
        TrackWarningsCodec.parse(diag(context).getString(KEY, null), Prefs(context).diagGeneration)[pkg] ?: 0
    } catch (_: Exception) {
        0
    }

    fun increment(context: Context, pkg: String) {
        try {
            val gen = Prefs(context).diagGeneration
            val counts = TrackWarningsCodec.parse(diag(context).getString(KEY, null), gen)
            diag(context).edit().putString(KEY, TrackWarningsCodec.write(TrackWarningsCodec.increment(counts, pkg), gen)).apply()
        } catch (_: Exception) {
            // Solo diagnostica: niente da fare.
        }
    }
}
