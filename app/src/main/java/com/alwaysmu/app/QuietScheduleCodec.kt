package com.alwaysmu.app

/**
 * Formato a righe dell'elenco delle ore di silenzio (Piano N° 16), chiave
 * `quiet_hours_windows`: intestazione «AMQH1», poi una riga per fascia
 * «inizio;fine;giorni» (minuti dalla mezzanotte e maschera dei giorni). Puro e testato.
 * Lettura fail-closed riga per riga: una riga invalida si scarta da sola, oltre
 * [QuietHoursPolicy.MAX_WINDOWS] si tengono le prime; intestazione assente o diversa =
 * null (chi legge usa allora la fascia singola delle versioni precedenti).
 */
object QuietScheduleCodec {
    const val HEADER = "AMQH1"

    fun write(windows: List<QuietWindow>): String =
        (listOf(HEADER) + windows.take(QuietHoursPolicy.MAX_WINDOWS).map {
            "${it.startMinute};${it.endMinute};${it.daysMask}"
        }).joinToString("\n")

    fun read(raw: String?): List<QuietWindow>? {
        if (raw == null) return null
        val lines = raw.split('\n')
        if (lines.firstOrNull()?.trim() != HEADER) return null
        return lines.drop(1).mapNotNull { line ->
            val parts = line.trim().split(';')
            if (parts.size != 3) return@mapNotNull null
            val nums = parts.map { it.toIntOrNull() ?: return@mapNotNull null }
            QuietWindow(nums[0], nums[1], nums[2]).takeIf { QuietHoursPolicy.isValid(it) }
        }.take(QuietHoursPolicy.MAX_WINDOWS)
    }
}
