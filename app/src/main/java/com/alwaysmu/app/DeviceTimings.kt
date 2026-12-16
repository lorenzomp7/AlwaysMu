package com.alwaysmu.app

/** Ultime misure «connessione -> prima nota» di un dispositivo (Piano N° 17), in ms. */
data class DeviceTimingEntry(val key: DeviceKey, val self: List<Long>, val cmd: List<Long>)

/**
 * Misure «connessione -> PLAYING» per dispositivo, nel file `alwaysmu_devices` (escluso dal backup)
 * alla chiave `device_timings`: intestazione `AMDT1`, poi una riga per dispositivo
 * `tipo|ultimi 2 byte dell'indirizzo|self|cmd|nome` con [self] (partita da sola) e [cmd] (partita
 * con AlwaysMu) in ms separati da virgola, al massimo [MAX_SAMPLES] ciascuno, al massimo
 * [DeviceProfiles.MAX_DEVICES] dispositivi (via il meno recente). Il formato AMDEV dei profili non
 * cambia. Logica pura: la finestra la calcola [ConnectionTimingPolicy].
 */
object DeviceTimings {
    const val HEADER = "AMDT1"
    const val MAX_SAMPLES = ConnectionTimingPolicy.MAX_SAMPLES
    const val MAX_RAW_CHARS = 16_000

    private val ADDR = Regex("^[0-9A-F]{2}:[0-9A-F]{2}$")

    fun parse(raw: String?): List<DeviceTimingEntry> {
        if (raw.isNullOrEmpty() || raw.length > MAX_RAW_CHARS) return emptyList()
        val lines = raw.split('\n')
        if (lines.first() != HEADER) return emptyList()
        val book = LinkedHashMap<DeviceKey, DeviceTimingEntry>()
        for (line in lines.drop(1)) {
            val e = parseLine(line) ?: continue
            book.remove(e.key)
            book[e.key] = e
        }
        return book.values.toList().takeLast(DeviceProfiles.MAX_DEVICES)
    }

    private fun parseLine(line: String): DeviceTimingEntry? {
        val f = line.split('|', limit = 5)
        if (f.size < 5) return null
        val kind = f[0].singleOrNull()?.let(DeviceKind::fromCode) ?: return null
        if (kind == DeviceKind.SPEAKER) return null
        val addr = f[1]
        if (addr.isNotEmpty() && (kind != DeviceKind.BLUETOOTH || !ADDR.matches(addr))) return null
        val self = samples(f[2]) ?: return null
        val cmd = samples(f[3]) ?: return null
        if (self.isEmpty() && cmd.isEmpty()) return null
        return DeviceTimingEntry(DeviceKey(kind, DeviceProfiles.sanitizeName(f[4]), addr), self, cmd)
    }

    /** Elenco di ms; un valore non numerico invalida la riga (null), uno fuori scala si toglie. */
    private fun samples(text: String): List<Long>? {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<Long>()
        for (token in text.split(',')) {
            val v = token.toLongOrNull() ?: return null
            if (v in 0..FirstNote.MAX_MS) out.add(v)
        }
        return out.takeLast(MAX_SAMPLES)
    }

    fun write(book: List<DeviceTimingEntry>): String {
        if (book.isEmpty()) return ""
        return (listOf(HEADER) + book.takeLast(DeviceProfiles.MAX_DEVICES).map {
            "${it.key.kind.code}|${it.key.addr}|${it.self.joinToString(",")}|${it.cmd.joinToString(",")}|${it.key.name}"
        }).joinToString("\n")
    }

    private fun find(book: List<DeviceTimingEntry>, key: DeviceKey?): DeviceTimingEntry? {
        val found = DeviceProfiles.find(book.map { DeviceProfile(it.key) }, key) ?: return null
        return book.firstOrNull { it.key == found.key }
    }

    /** Misure «partita da sola» del dispositivo (vuoto se non ce ne sono). */
    fun samplesFor(raw: String?, key: DeviceKey?): List<Long> = find(parse(raw), key)?.self.orEmpty()

    /**
     * Testo aggiornato con la misura [ms] di una prima nota ([detail] SELF o CMD, come nel registro),
     * o null se non c'è nulla da salvare: dispositivo assente o altoparlante, OTHER, UNKNOWN e LATE,
     * misura fuori scala.
     */
    fun record(raw: String?, key: DeviceKey?, detail: String, ms: Long): String? {
        if (key == null || key.kind == DeviceKind.SPEAKER || ms !in 0..FirstNote.MAX_MS) return null
        if (detail != "SELF" && detail != "CMD") return null
        val book = parse(raw)
        val old = find(book, key)
        val self = if (detail == "SELF") ((old?.self.orEmpty()) + ms).takeLast(MAX_SAMPLES) else old?.self.orEmpty()
        val cmd = if (detail == "CMD") ((old?.cmd.orEmpty()) + ms).takeLast(MAX_SAMPLES) else old?.cmd.orEmpty()
        val entry = DeviceTimingEntry(key, self, cmd)
        return write(book.filter { it !== old } + entry)
    }

    /**
     * Dispositivo a cui attribuire la prima nota di questa connessione: null (nessuna misura, né SELF
     * né CMD) se la musica suonava già alla connessione, perché allora la prima nota arriva a fine
     * finestra e non è una partenza da sola.
     */
    fun recordKey(key: DeviceKey?, musicPlayingAtConnect: Boolean): DeviceKey? =
        if (musicPlayingAtConnect) null else key

    /** Attesa fissata a mano dal profilo; mai per l'altoparlante (come [DeviceProfiles.resolve]). */
    fun manualGraceSec(profile: DeviceProfile?): Int? =
        if (profile == null || profile.key.kind == DeviceKind.SPEAKER) null else profile.graceSec

    /** Misure del dispositivo, per rimetterle con [restore] dopo «Annulla». */
    fun entryFor(raw: String?, key: DeviceKey?): DeviceTimingEntry? = find(parse(raw), key)

    /** Rimette [entry] (da [entryFor]) se il dispositivo non ne ha di nuove nel frattempo. */
    fun restore(raw: String?, entry: DeviceTimingEntry?): String? {
        if (entry == null) return raw
        val book = parse(raw)
        return if (find(book, entry.key) != null) raw else write(book + entry)
    }

    /** Testo senza le misure del dispositivo ([raw] com'era se non ce ne sono). */
    fun remove(raw: String?, key: DeviceKey?): String? {
        val book = parse(raw)
        val old = find(book, key) ?: return raw
        return write(book.filter { it !== old })
    }
}
