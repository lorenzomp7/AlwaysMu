package com.alwaysmu.app

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Ore di silenzio (Piano N° 16): una sola fascia, spenta di default (23:00–07:00, tutti i
 * giorni). [startMinute]/[endMinute] sono minuti dalla mezzanotte locale, fascia
 * [inizio, fine); se la fine è prima dell'inizio la fascia è notturna e i giorni
 * ([daysMask], bit 0 = lunedì … bit 6 = domenica) sono quelli dell'inizio: «venerdì
 * 23:00–07:00» copre fino alle 07:00 del sabato. Inizio uguale alla fine o nessun giorno
 * scelto è invalido: il dialogo non lo salva e, se arriva dalle preferenze corrotte, vale
 * fail-open (nessun silenzio), come una fascia spenta.
 */
data class QuietHours(
    val enabled: Boolean = false,
    val startMinute: Int = QuietHoursPolicy.DEFAULT_START_MINUTE,
    val endMinute: Int = QuietHoursPolicy.DEFAULT_END_MINUTE,
    val daysMask: Int = QuietHoursPolicy.ALL_DAYS,
)

/** Silenzio adesso e prossimo cambio di stato (ora reale, null se spento o invalido). */
data class QuietState(val quiet: Boolean, val nextTransitionMs: Long?)

/** Logica pura delle ore di silenzio (Piano N° 16), testata sulla JVM. */
object QuietHoursPolicy {
    const val DEFAULT_START_MINUTE = 23 * 60
    const val DEFAULT_END_MINUTE = 7 * 60
    const val ALL_DAYS = 0b1111111

    /**
     * Stato dell'allarme di transizione sconosciuto: non ancora deciso in questa istanza
     * oppure allarme già consegnato e consumato. Diverso da null (nessun allarme
     * programmato): con lo stato sconosciuto il prossimo controllo riprogramma sempre.
     */
    const val ALARM_UNKNOWN_MS = -1L

    /** Fascia salvabile: orari del giorno, inizio ≠ fine, almeno un giorno e solo bit lun–dom. */
    fun isValid(q: QuietHours): Boolean =
        q.startMinute in 0..1439 && q.endMinute in 0..1439 && q.startMinute != q.endMinute &&
            q.daysMask in 1..ALL_DAYS

    /**
     * Le ore di silenzio valgono sul dispositivo attivo (Piano N° 16, per profilo): nella fascia
     * ([quiet]) tranne che sui dispositivi con «Ignora le ore di silenzio» ([ignoreQuietHours]).
     */
    fun appliesTo(quiet: Boolean, ignoreQuietHours: Boolean): Boolean = quiet && !ignoreQuietHours

    /** true se [nowMs] (ora reale) cade nella fascia, in ora locale di [zone] (mai in cache). */
    fun isQuiet(q: QuietHours, nowMs: Long, zone: ZoneId): Boolean {
        if (!q.enabled || !isValid(q)) return false
        val local = Instant.ofEpochMilli(nowMs).atZone(zone)
        val second = local.toLocalTime().toSecondOfDay()
        val start = q.startMinute * 60
        val end = q.endMinute * 60
        return if (q.endMinute > q.startMinute) {
            daySelected(q, local.toLocalDate()) && second >= start && second < end
        } else {
            // Notturna: la sera conta il giorno di oggi, la mattina quello di ieri (l'inizio).
            (second >= start && daySelected(q, local.toLocalDate())) ||
                (second < end && daySelected(q, local.toLocalDate().minusDays(1)))
        }
    }

    /** Stato completo a [nowMs]: silenzio e prossimo inizio/fine. */
    fun state(q: QuietHours, nowMs: Long, zone: ZoneId): QuietState =
        QuietState(isQuiet(q, nowMs, zone), nextTransitionMs(q, nowMs, zone))

    /**
     * Dettaglio della riga QUIET per il controllo che vede [quiet] dopo
     * [previousQuiet] (null = primo controllo di questa istanza): solo i cambi
     * osservati si registrano, START entrando nella fascia ed END uscendone. Il primo
     * controllo inizializza soltanto, senza riga: un riavvio del servizio già nella
     * fascia non duplica lo START e uno fuori fascia non inventa un END.
     */
    fun transitionLogDetail(previousQuiet: Boolean?, quiet: Boolean): String? = when {
        previousQuiet == null || previousQuiet == quiet -> null
        quiet -> "START"
        else -> "END"
    }

    /**
     * true se l'allarme di transizione va (ri)programmato o cancellato: l'istante
     * voluto ([nextTransitionMs], null = nessun allarme) differisce da quello
     * programmato ([programmedAtMs], null = nessuno, [ALARM_UNKNOWN_MS] = sconosciuto).
     * Alla consegna dell'allarme il servizio azzera lo stato a [ALARM_UNKNOWN_MS]:
     * se poi l'orologio torna indietro prima della stessa transizione, il controllo
     * da TIME_CHANGED la riprogramma invece di credere ancora vivo l'allarme consumato.
     */
    fun shouldProgramAlarm(programmedAtMs: Long?, nextTransitionMs: Long?): Boolean =
        programmedAtMs != nextTransitionMs

    /**
     * Prossimo istante (ora reale, > [nowMs]) in cui lo stato cambia: il prossimo inizio se
     * ora non è silenzio, la prossima fine se lo è. Candidati: i confini inizio/fine delle
     * date da −2 a +10 giorni (la fascia notturna iniziata ieri e la prossima occorrenza
     * settimanale ci stanno), convertiti con gli offset validi di [zone]: un confine nel
     * buco dell'ora legale (orario locale inesistente) cade sull'istante del salto, uno
     * nell'ora ripetuta vale in entrambe le passate; in più le transizioni del fuso, dove
     * l'ora locale salta dentro o fuori la fascia senza toccare un confine. Vince il primo
     * candidato in cui [isQuiet] cambia davvero. Null se spento o invalido (fail-open).
     */
    fun nextTransitionMs(q: QuietHours, nowMs: Long, zone: ZoneId): Long? {
        if (!q.enabled || !isValid(q)) return null
        val current = isQuiet(q, nowMs, zone)
        val rules = zone.rules
        val candidates = sortedSetOf<Long>()
        val base = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        for (offset in -2..10) {
            val date = base.plusDays(offset.toLong())
            if (!daySelected(q, date)) continue
            addBoundary(candidates, date, q.startMinute, zone)
            val endDate = if (q.endMinute > q.startMinute) date else date.plusDays(1)
            addBoundary(candidates, endDate, q.endMinute, zone)
        }
        // Salti del fuso nella finestra: anche loro possono far entrare o uscire dalla fascia.
        val horizon = nowMs + 11L * 24 * 60 * 60 * 1000
        var transition = rules.nextTransition(Instant.ofEpochMilli(nowMs))
        var guard = 0
        while (transition != null && transition.instant.toEpochMilli() <= horizon && guard++ < 16) {
            candidates += transition.instant.toEpochMilli()
            transition = rules.nextTransition(transition.instant)
        }
        return candidates.firstOrNull { it > nowMs && isQuiet(q, it, zone) != current }
    }

    /** Confine locale [date] + [minute]: entrambe le passate se ripetuto, il salto se inesistente. */
    private fun addBoundary(out: MutableSet<Long>, date: LocalDate, minute: Int, zone: ZoneId) {
        val local = LocalDateTime.of(date, java.time.LocalTime.of(minute / 60, minute % 60))
        val offsets = zone.rules.getValidOffsets(local)
        if (offsets.isEmpty()) {
            // Buco dell'ora legale: l'ora locale salta oltre il confine all'istante del salto.
            zone.rules.getTransition(local)?.let { out += it.instant.toEpochMilli() }
        } else {
            for (offset in offsets) out += local.toInstant(offset).toEpochMilli()
        }
    }

    private fun daySelected(q: QuietHours, date: LocalDate): Boolean =
        q.daysMask and (1 shl (date.dayOfWeek.value - 1)) != 0

    /** «23:00», «07:00», «00:05». */
    fun formatMinute(minute: Int): String {
        val m = minute.coerceIn(0, 1439)
        return "${(m / 60).toString().padStart(2, '0')}:${(m % 60).toString().padStart(2, '0')}"
    }

    /** «tutti i giorni», «lun–ven», «sab e dom», «lun, mer e ven»; nessun giorno: «nessun giorno». */
    fun daysLabel(daysMask: Int): String {
        val mask = daysMask and ALL_DAYS
        if (mask == 0) return "nessun giorno"
        if (mask == ALL_DAYS) return "tutti i giorni"
        val names = listOf("lun", "mar", "mer", "gio", "ven", "sab", "dom")
        val parts = mutableListOf<String>()
        var day = 0
        while (day < 7) {
            if (mask and (1 shl day) == 0) {
                day++
                continue
            }
            var last = day
            while (last + 1 < 7 && mask and (1 shl (last + 1)) != 0) last++
            when {
                last - day >= 2 -> parts += "${names[day]}–${names[last]}"
                last == day + 1 -> {
                    parts += names[day]
                    parts += names[last]
                }
                else -> parts += names[day]
            }
            day = last + 1
        }
        return if (parts.size == 1) parts[0]
        else parts.dropLast(1).joinToString(", ") + " e " + parts.last()
    }

    /** Riepilogo per la schermata principale: «23:00–07:00 · tutti i giorni». */
    fun summary(q: QuietHours): String =
        "${formatMinute(q.startMinute)}–${formatMinute(q.endMinute)} · ${daysLabel(q.daysMask)}"
}
