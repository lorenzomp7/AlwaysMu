package com.alwaysmu.app

import android.content.Context
import android.content.SharedPreferences

/** Impostazioni persistenti dell'app. */
class Prefs(context: Context) {
    val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    /**
     * Registro e metodi ricordati in un file a parte: lo stato, salvato a ogni controllo in [sp],
     * non riscrive anche loro. Escluso da backup e trasferimento (res/xml/backup_rules.xml e
     * data_extraction_rules.xml): il registro ha i nomi dei dispositivi collegati (Piano N° 7).
     */
    val diag: SharedPreferences =
        context.applicationContext.getSharedPreferences(DIAG_NAME, Context.MODE_PRIVATE)

    /**
     * Profili per dispositivo (Piano N° 10) in un terzo file, escluso dal backup (res/xml/backup_rules.xml
     * e data_extraction_rules.xml): contiene i nomi dei dispositivi.
     */
    val devices: SharedPreferences =
        context.applicationContext.getSharedPreferences(DEVICES_NAME, Context.MODE_PRIVATE)

    /**
     * Pagine scelte da aprire al posto dell'app (Piano N° 33,
     * [UrlFallbackPolicy]) in un quinto file, escluso dal backup e dal
     * trasferimento (res/xml/backup_rules.xml e data_extraction_rules.xml):
     * gli indirizzi restano solo su questo telefono e non finiscono mai in
     * registro, stato, notifica o diagnostica.
     */
    val urls: SharedPreferences =
        context.applicationContext.getSharedPreferences(URLS_NAME, Context.MODE_PRIVATE)

    /**
     * App scelta: una delle app note, un'app qualsiasi scelta con "Altra
     * app…" oppure la voce «App musicale predefinita» (Piano N° 42, chiave
     * speciale [DefaultMusicAppPolicy.KEY] salvata come le altre scelte;
     * per lei [KEY_CUSTOM_LABEL] non vale e si salva null).
     */
    var selectedApp: MusicApp
        get() {
            val pkg = MusicApp.normalizeKey(sp.getString(KEY_APP, null)) ?: return MusicApp.KNOWN.first()
            if (DefaultMusicAppPolicy.isDefaultKey(pkg)) return MusicApp.DEFAULT
            MusicApp.findKnown(pkg)?.let { return it }
            return MusicApp(sp.getString(KEY_CUSTOM_LABEL, null) ?: pkg, listOf(pkg))
        }
        set(v) = sp.edit()
            .putString(KEY_APP, v.key)
            .putString(
                KEY_CUSTOM_LABEL,
                if (MusicApp.findKnown(v.key) == null && !v.isDefaultChoice) v.label else null,
            )
            .apply()

    /** Volume desiderato in percentuale (0-100) del volume multimediale massimo. */
    var volumePercent: Int
        get() = sp.getInt(KEY_VOLUME, 50)
        set(v) = sp.edit().putInt(KEY_VOLUME, v.coerceIn(0, 100)).apply()

    /**
     * Scelta «solo all'avvio / sempre» (Piano N° 11): true = volume reimpostato a ogni
     * controllo, false = solo quando AlwaysMu avvia la musica. Chiave invariata
     * (`enforce_volume`): le preferenze esistenti valgono come prima.
     */
    var enforceVolume: Boolean
        get() = sp.getBoolean(KEY_ENFORCE_VOLUME, false)
        set(v) = sp.edit().putBoolean(KEY_ENFORCE_VOLUME, v).apply()

    /** Tiene la CPU sveglia per controllare a intervalli regolari (da 10 s a 1 ora) anche a schermo spento. */
    var keepAwake: Boolean
        get() = sp.getBoolean(KEY_KEEP_AWAKE, true)
        set(v) = sp.edit().putBoolean(KEY_KEEP_AWAKE, v).apply()

    /** Ogni quanti secondi controllare (10 s – 1 ora). */
    var intervalSeconds: Int
        get() = sp.getInt(KEY_INTERVAL, 30).coerceIn(MIN_INTERVAL_S, MAX_INTERVAL_S)
        set(v) = sp.edit().putInt(KEY_INTERVAL, v.coerceIn(MIN_INTERVAL_S, MAX_INTERVAL_S)).apply()

    /** Se true apre l'app musicale prima di premere play (invece di premere play "al buio"). */
    var openAppFirst: Boolean
        get() = sp.getBoolean(KEY_OPEN_FIRST, false)
        set(v) = sp.edit().putBoolean(KEY_OPEN_FIRST, v).apply()

    /**
     * «Alza il volume gradualmente» (Piano N° 28, [VolumeRampPolicy]): spento
     * di default ed è il valore «generale» (per dispositivo vince il profilo, AMDEV8);
     * acceso, quando AlwaysMu imposta un volume più alto parte 2 passi sotto e sale di
     * un indice ogni 500 ms, dopo che la musica è partita. La discesa resta immediata.
     * Un valore di tipo corrotto vale spento.
     */
    var gradualVolumeEnabled: Boolean
        get() = try {
            sp.getBoolean(KEY_GRADUAL_VOLUME_ENABLED, false)
        } catch (_: ClassCastException) {
            false
        }
        set(v) = sp.edit().putBoolean(KEY_GRADUAL_VOLUME_ENABLED, v).apply()

    /**
     * «Avvisami se non posso aprire l'app musicale» (Piano N° 39,
     * [LaunchFallbackPolicy]): spento di default; acceso, se l'apertura in
     * background è bloccata AlwaysMu mostra una notifica toccabile per
     * riprovare subito. Valore corrotto = spento.
     */
    var launchFallbackNotificationEnabled: Boolean
        get() = try {
            sp.getBoolean(KEY_LAUNCH_FALLBACK_NOTIFICATION_ENABLED, false)
        } catch (_: ClassCastException) {
            false
        }
        set(v) = sp.edit().putBoolean(KEY_LAUNCH_FALLBACK_NOTIFICATION_ENABLED, v).apply()

    /**
     * «Torna alla Home dopo l'avvio» (Piano N° 40, [HomeReturnPolicy]):
     * opt-in globale, spento di default; acceso, dopo un'apertura riuscita
     * dell'app musicale con schermo acceso e telefono sbloccato e la musica
     * partita verificata, AlwaysMu chiede la schermata Home. La variante
     * per-dispositivo dell'Excel è rinviata: qui vale solo la scelta
     * globale. Valore corrotto = spento.
     */
    var homeReturnEnabled: Boolean
        get() = try {
            sp.getBoolean(KEY_HOME_RETURN_ENABLED, false)
        } catch (_: ClassCastException) {
            false
        }
        set(v) = sp.edit().putBoolean(KEY_HOME_RETURN_ENABLED, v).apply()

    /**
     * Ora reale dell'ultima presentazione dell'avviso di ripartenza (Piano
     * N° 39): cooldown anti-spam di 30 minuti tra due presentazioni.
     * Assente o corrotta = 0 (nessun cooldown).
     */
    var launchFallbackLastShownAt: Long
        get() = try {
            sp.getLong(KEY_LAUNCH_FALLBACK_LAST_SHOWN_AT, 0L).coerceAtLeast(0L)
        } catch (_: ClassCastException) {
            0L
        }
        set(v) = sp.edit().putLong(KEY_LAUNCH_FALLBACK_LAST_SHOWN_AT, v.coerceAtLeast(0L)).apply()

    /**
     * Prima configurazione (Piano N° 57, [FirstRunPolicy]): null = chiave assente
     * (mai vista, o versione precedente senza la chiave), false = in corso,
     * true = completata o saltata. Un valore di tipo corrotto vale true: meglio
     * non mostrare la carta che mostrarla a chi l'ha già chiusa. La scrittura è
     * sincrona ([android.content.SharedPreferences.Editor.commit]): il false
     * iniziale e il true finale devono essere su disco prima che l'app possa
     * essere chiusa, altrimenti la carta ricomparirebbe o sparirebbe a metà.
     */
    var firstRunSetupDone: Boolean?
        get() = try {
            if (sp.contains(KEY_FIRST_RUN_SETUP_DONE)) {
                sp.getBoolean(KEY_FIRST_RUN_SETUP_DONE, false)
            } else {
                null
            }
        } catch (_: ClassCastException) {
            true
        }
        set(v) {
            val editor = sp.edit()
            if (v == null) editor.remove(KEY_FIRST_RUN_SETUP_DONE)
            else editor.putBoolean(KEY_FIRST_RUN_SETUP_DONE, v)
            editor.commit()
        }

    /**
     * Stato espanso di una sezione collassabile (Piano N° 59,
     * [SectionCollapsePolicy]): null = chiave assente o valore di tipo
     * corrotto (decide la configurazione attiva, poi il default
     * collassato), altrimenti lo stato scelto dall'utente, che vince
     * sempre. La scrittura avviene SOLO al tocco dell'utente sul toggle,
     * mai in setup/init: una scrittura all'apertura farebbe sembrare
     * «vecchia» una prima installazione allo snapshot della prima
     * configurazione ([hasAnySavedPreference], Piano N° 57).
     */
    fun sectionExpanded(section: CollapsibleSection): Boolean? = try {
        val key = SectionCollapsePolicy.prefKey(section)
        if (sp.contains(key)) sp.getBoolean(key, false) else null
    } catch (_: ClassCastException) {
        null
    }

    /** Salva lo stato espanso scelto dall'utente toccando il toggle (Piano N° 59). */
    fun setSectionExpanded(section: CollapsibleSection, expanded: Boolean) =
        sp.edit().putBoolean(SectionCollapsePolicy.prefKey(section), expanded).apply()

    /**
     * true se esiste già qualche preferenza salvata in [sp], [diag], [devices] o [urls]:
     * distingue una prima installazione da un utente di una versione precedente
     * senza la chiave della prima configurazione ([FirstRunPolicy.decide]). Il
     * vecchio file dei token delle scorciatoie (Piano N° 64, ora tolto) non conta:
     * li generava l'app da sola, non erano un segno d'uso. Va letta
     * prima di qualsiasi scrittura delle preferenze, altrimenti anche una prima
     * installazione risulterebbe «vecchia».
     */
    fun hasAnySavedPreference(): Boolean =
        sp.all.isNotEmpty() || diag.all.isNotEmpty() || devices.all.isNotEmpty() ||
            urls.all.isNotEmpty()

    /**
     * Ore di silenzio (Piano N° 16, [QuietHoursPolicy]): spente di default, 23:00–07:00 tutti
     * i giorni. Lettura validata: valori corrotti o fascia invalida (inizio = fine, nessun
     * giorno) valgono fail-open, cioè la fascia predefinita spenta. Scrittura atomica delle
     * quattro chiavi in un solo edit; una fascia invalida non si salva.
     */
    val quietHours: QuietHours
        get() = try {
            val q = QuietHours(
                enabled = sp.getBoolean(KEY_QUIET_HOURS_ENABLED, false),
                startMinute = sp.getInt(KEY_QUIET_HOURS_START, QuietHoursPolicy.DEFAULT_START_MINUTE),
                endMinute = sp.getInt(KEY_QUIET_HOURS_END, QuietHoursPolicy.DEFAULT_END_MINUTE),
                daysMask = sp.getInt(KEY_QUIET_HOURS_DAYS, QuietHoursPolicy.ALL_DAYS),
            )
            if (QuietHoursPolicy.isValid(q)) q else QuietHours()
        } catch (_: ClassCastException) {
            QuietHours()
        }

    fun setQuietHours(q: QuietHours) {
        if (!QuietHoursPolicy.isValid(q)) return
        sp.edit()
            .putBoolean(KEY_QUIET_HOURS_ENABLED, q.enabled)
            .putInt(KEY_QUIET_HOURS_START, q.startMinute)
            .putInt(KEY_QUIET_HOURS_END, q.endMinute)
            .putInt(KEY_QUIET_HOURS_DAYS, q.daysMask)
            .apply()
    }

    /**
     * Ore di silenzio come elenco di fasce (Piano N° 16). Interruttore nella chiave di sempre;
     * fasce nella chiave [KEY_QUIET_HOURS_WINDOWS] (AMQH1). Se quella chiave manca o non si
     * legge, la fascia singola delle versioni precedenti ([quietHours]) diventa la prima e
     * unica fascia ([QuietHoursPolicy.fromLegacy]); le chiavi vecchie non si cancellano. Se
     * una versione precedente le ha cambiate dopo, la sua fascia diventa la prima
     * ([QuietHoursPolicy.reconcile]).
     */
    val quietSchedule: QuietSchedule
        get() {
            val legacy = quietHours
            val raw = try {
                sp.getString(KEY_QUIET_HOURS_WINDOWS, null)
            } catch (_: ClassCastException) {
                null
            }
            val windows = QuietScheduleCodec.read(raw) ?: return QuietHoursPolicy.fromLegacy(legacy)
            // Interruttore letto così com'è: con l'elenco vuoto le chiavi vecchie contengono
            // la fascia «mai», invalida, e [quietHours] tornerebbe la predefinita spenta.
            val enabled = try {
                sp.getBoolean(KEY_QUIET_HOURS_ENABLED, false)
            } catch (_: ClassCastException) {
                false
            }
            return QuietSchedule(enabled, QuietHoursPolicy.reconcile(legacyWindowRaw(), windows))
        }

    /** Chiavi della fascia singola così come sono, senza validare; null se ne manca una. */
    private fun legacyWindowRaw(): QuietWindow? = try {
        if (!sp.contains(KEY_QUIET_HOURS_START) || !sp.contains(KEY_QUIET_HOURS_END) ||
            !sp.contains(KEY_QUIET_HOURS_DAYS)
        ) {
            null
        } else {
            QuietWindow(
                sp.getInt(KEY_QUIET_HOURS_START, 0),
                sp.getInt(KEY_QUIET_HOURS_END, 0),
                sp.getInt(KEY_QUIET_HOURS_DAYS, 0),
            )
        }
    } catch (_: ClassCastException) {
        null
    }

    /**
     * Scrittura atomica dell'elenco: interruttore, fasce e, per chi torna a una versione
     * precedente, la prima fascia anche nelle chiavi della fascia singola. Elenco invalido
     * (oltre [QuietHoursPolicy.MAX_WINDOWS] fasce o una fascia invalida) non si salva:
     * false, e chi chiama non conferma nulla.
     */
    fun setQuietSchedule(s: QuietSchedule): Boolean {
        if (!QuietHoursPolicy.isValid(s)) return false
        val edit = sp.edit()
            .putBoolean(KEY_QUIET_HOURS_ENABLED, s.enabled)
            .putString(KEY_QUIET_HOURS_WINDOWS, QuietScheduleCodec.write(s.windows))
        // Prima fascia, o la fascia «mai» con l'elenco vuoto: una versione precedente non
        // riattiva una fascia cancellata ([QuietHoursPolicy.legacyFor]).
        val legacy = QuietHoursPolicy.legacyFor(s.windows)
        edit.putInt(KEY_QUIET_HOURS_START, legacy.startMinute)
            .putInt(KEY_QUIET_HOURS_END, legacy.endMinute)
            .putInt(KEY_QUIET_HOURS_DAYS, legacy.daysMask)
        edit.apply()
        return true
    }

    /** Dove la musica può partire: solo Bluetooth e cuffie (predefinito) o anche l'altoparlante. */
    var startOutput: OutputSetting
        get() = OutputPolicy.parseSetting(sp.getString(KEY_START_OUTPUT, null))
        set(v) = sp.edit().putString(KEY_START_OUTPUT, v.key).apply()

    /**
     * Quando cuffie o auto si sono scollegate l'ultima volta (SystemClock.elapsedRealtime, 0 = mai).
     * Dopo un riavvio del telefono il valore risulta "nel futuro" e viene ignorato.
     */
    var lastNoisyElapsed: Long
        get() = sp.getLong(KEY_LAST_NOISY, 0L)
        set(v) = sp.edit().putLong(KEY_LAST_NOISY, v).apply()

    /** Numero di boot del telefono quando è stato salvato [lastNoisyElapsed] (-1 = sconosciuto). */
    var lastNoisyBoot: Int
        get() = sp.getInt(KEY_LAST_NOISY_BOOT, -1)
        set(v) = sp.edit().putInt(KEY_LAST_NOISY_BOOT, v).apply()

    /** Tentativi di apertura dell'app falliti consecutivamente e ultimo avvio (ora reale). */
    val relaunchFailureCount: Int
        get() = sp.getInt(KEY_RELAUNCH_FAILURES, 0).coerceIn(0, RelaunchBackoff.MAX_FAILURES)

    val lastRelaunchAttemptAtMs: Long
        get() = sp.getLong(KEY_LAST_RELAUNCH_ATTEMPT, 0L).coerceAtLeast(0L)

    val relaunchFailureNoticeSent: Boolean
        get() = sp.getBoolean(KEY_RELAUNCH_NOTICE_SENT, false)

    /** Fine dell'attesa per la rete (Piano N° 26, ora reale; 0 = nessuna). */
    val relaunchOfflineUntilMs: Long
        get() = try {
            sp.getLong(KEY_RELAUNCH_OFFLINE_UNTIL, 0L).coerceAtLeast(0L)
        } catch (_: ClassCastException) {
            0L
        }

    fun setRelaunchBackoff(failures: Int, lastAttemptAtMs: Long, noticeSent: Boolean, offlineUntilMs: Long = 0L) = sp.edit()
        .putInt(KEY_RELAUNCH_FAILURES, failures.coerceIn(0, RelaunchBackoff.MAX_FAILURES))
        .putLong(KEY_LAST_RELAUNCH_ATTEMPT, lastAttemptAtMs.coerceAtLeast(0L))
        .putBoolean(KEY_RELAUNCH_NOTICE_SENT, noticeSent)
        .putLong(KEY_RELAUNCH_OFFLINE_UNTIL, offlineUntilMs.coerceAtLeast(0L))
        .apply()

    /**
     * Fine dell'attesa dopo un aggiornamento (Piano N° 37; SystemClock.elapsedRealtime, 0 = nessuna) e
     * numero di boot quando è stata salvata (-1 = sconosciuto): l'attesa sopravvive a un riavvio del
     * servizio; all'avvio la rilegge [StartupHold.restoreUpdate].
     */
    val startupUpdateUntilElapsed: Long
        get() = sp.getLong(KEY_STARTUP_UPDATE_UNTIL, 0L)
    val startupUpdateBoot: Int
        get() = sp.getInt(KEY_STARTUP_UPDATE_BOOT, -1)

    fun setStartupUpdate(untilElapsed: Long, boot: Int) = sp.edit()
        .putLong(KEY_STARTUP_UPDATE_UNTIL, untilElapsed)
        .putInt(KEY_STARTUP_UPDATE_BOOT, boot)
        .apply()

    /** Fine della pausa a tempo (SystemClock.elapsedRealtime, 0 = nessuna). */
    val snoozeUntil: Long
        get() = sp.getLong(KEY_SNOOZE_UNTIL, 0L)

    /** Pausa fino alla prossima connessione di cuffie o auto. */
    val snoozeUntilReconnect: Boolean
        get() = sp.getBoolean(KEY_SNOOZE_RECONNECT, false)

    /** La pausa a tempo è stata messa da AlwaysMu dopo una pausa dell'utente. */
    val snoozeIsAuto: Boolean
        get() = sp.getBoolean(KEY_SNOOZE_AUTO, false)

    /** Minuti di attesa dopo una pausa dell'utente (0 = non aspettare, massimo 120). */
    var autoPauseMinutes: Int
        get() = SnoozePolicy.clampAutoMinutes(sp.getInt(KEY_AUTO_PAUSE_MIN, SnoozePolicy.AUTO_DEFAULT_MIN))
        set(v) = sp.edit().putInt(KEY_AUTO_PAUSE_MIN, SnoozePolicy.clampAutoMinutes(v)).apply()

    /** Secondi di attesa dopo la connessione di cuffie o auto (0–30; almeno 10 con le app che riprendono da sole). */
    var connectGraceSeconds: Int
        get() = ConnectGrace.clampSeconds(sp.getInt(KEY_CONNECT_GRACE_S, ConnectGrace.DEFAULT_GRACE_S))
        set(v) = sp.edit().putInt(KEY_CONNECT_GRACE_S, ConnectGrace.clampSeconds(v)).apply()

    /**
     * «Tasto di riserva PLAY_PAUSE» (Piano N° 49), per app (chiave di [MusicApp.key]):
     * spento di default, si usa solo se l'app ignora il tasto PLAY.
     */
    fun playPauseFallback(appKey: String): Boolean =
        appKey in (sp.getStringSet(KEY_PLAY_PAUSE_FALLBACK, null) ?: emptySet())

    fun setPlayPauseFallback(appKey: String, on: Boolean) {
        val saved = sp.getStringSet(KEY_PLAY_PAUSE_FALLBACK, null) ?: emptySet()
        sp.edit().putStringSet(KEY_PLAY_PAUSE_FALLBACK, withPackage(saved, appKey, on)).apply()
    }

    /**
     * «Ricerca vuota» play-from-search (Piano N° 13, [PlayFromSearchPolicy]), per app (chiave di
     * [MusicApp.key]): spento di default, ultima risorsa quando non c'è niente da riprendere.
     */
    fun playFromSearch(appKey: String): Boolean =
        appKey in (sp.getStringSet(KEY_PLAY_FROM_SEARCH, null) ?: emptySet())

    fun setPlayFromSearch(appKey: String, on: Boolean) {
        val saved = sp.getStringSet(KEY_PLAY_FROM_SEARCH, null) ?: emptySet()
        sp.edit().putStringSet(KEY_PLAY_FROM_SEARCH, withPackage(saved, appKey, on)).apply()
    }

    /**
     * «Ha contenuti scaricati» (Piano N° 26), per app (chiave di [MusicApp.key]): spento di
     * default; acceso, l'app può suonare anche senza rete e AlwaysMu non aspetta la connessione.
     */
    fun hasOfflineContent(appKey: String): Boolean =
        appKey in (sp.getStringSet(KEY_OFFLINE_CONTENT, null) ?: emptySet())

    fun setHasOfflineContent(appKey: String, on: Boolean) {
        val saved = sp.getStringSet(KEY_OFFLINE_CONTENT, null) ?: emptySet()
        sp.edit().putStringSet(KEY_OFFLINE_CONTENT, withPackage(saved, appKey, on)).apply()
    }

    /**
     * «Play dalla notifica multimediale» (Piano N° 12, [NotificationPlayPolicy]), per app
     * con la stessa chiave delle opzioni PLAY_PAUSE e ricerca vuota (app nota o pacchetto
     * risolto della predefinita, mai la chiave speciale `@default_music_app`): spento di
     * default, vale solo nella versione completa. Valore corrotto = spento (fail-closed).
     */
    fun notificationPlay(appKey: String): Boolean = try {
        appKey in (sp.getStringSet(KEY_NOTIFICATION_PLAY, null) ?: emptySet())
    } catch (_: ClassCastException) {
        false
    }

    fun setNotificationPlay(appKey: String, on: Boolean) {
        val saved = try {
            sp.getStringSet(KEY_NOTIFICATION_PLAY, null) ?: emptySet()
        } catch (_: ClassCastException) {
            emptySet()
        }
        sp.edit().putStringSet(KEY_NOTIFICATION_PLAY, withPackage(saved, appKey, on)).apply()
    }

    /** Numero di boot del telefono quando è stata salvata la pausa a tempo o «fino alla connessione» (-1 = sconosciuto). */
    val snoozeBoot: Int
        get() = sp.getInt(KEY_SNOOZE_BOOT, -1)

    fun setTimedSnooze(untilElapsed: Long, auto: Boolean, boot: Int) = sp.edit()
        .putLong(KEY_SNOOZE_UNTIL, untilElapsed)
        .putBoolean(KEY_SNOOZE_AUTO, auto)
        .putBoolean(KEY_SNOOZE_RECONNECT, false)
        .putInt(KEY_SNOOZE_BOOT, boot)
        .apply()

    /** Pausa «fino alla connessione»; [boot] (anche in [snoozeBoot]) serve a toglierla dopo un riavvio. */
    fun setReconnectSnooze(boot: Int) = sp.edit()
        .putLong(KEY_SNOOZE_UNTIL, 0L)
        .putBoolean(KEY_SNOOZE_AUTO, false)
        .putBoolean(KEY_SNOOZE_RECONNECT, true)
        .putInt(KEY_SNOOZE_BOOT, boot)
        .apply()

    fun clearSnooze() = sp.edit()
        .putLong(KEY_SNOOZE_UNTIL, 0L)
        .putBoolean(KEY_SNOOZE_AUTO, false)
        .putBoolean(KEY_SNOOZE_RECONNECT, false)
        .apply()

    /** Toglie solo la pausa a tempo (scaduta o non più valida dopo un riavvio del telefono). */
    fun clearTimedSnooze() = sp.edit()
        .putLong(KEY_SNOOZE_UNTIL, 0L)
        .putBoolean(KEY_SNOOZE_AUTO, false)
        .apply()

    /** Il servizio deve essere attivo (anche dopo un riavvio del telefono). */
    var enabled: Boolean
        get() = sp.getBoolean(KEY_ENABLED, false)
        set(v) = sp.edit().putBoolean(KEY_ENABLED, v).apply()

    var lastStatus: String
        get() = sp.getString(KEY_STATUS, "") ?: ""
        set(v) = sp.edit().putString(KEY_STATUS, v).apply()

    /** Registro «Ultimi comandi» (Piano N° 7), formato di [EventLog]. */
    var eventLogRaw: String?
        get() = diag.getString(KEY_EVENT_LOG, null)
        set(v) = diag.edit().putString(KEY_EVENT_LOG, v).apply()

    /** Metodi ricordati per app (Piano N° 9), formato di [MethodStatsCodec]. */
    var methodStatsRaw: String?
        get() = diag.getString(KEY_METHOD_STATS, null)
        set(v) = diag.edit().putString(KEY_METHOD_STATS, v).apply()

    /**
     * Ultimi controlli di compatibilità (Piano N° 21, Fase A), formato di
     * [CompatibilityChecksCodec]: solo pacchetti e codici, nello stesso file
     * [diag] di registro e metodi ricordati (nessun file nuovo; il file è
     * escluso dal backup). Si scrive solo dopo un controllo esplicito riuscito.
     */
    var compatChecksRaw: String?
        get() = try {
            diag.getString(KEY_COMPAT_CHECKS, null)
        } catch (_: ClassCastException) {
            null
        }
        set(v) = diag.edit().putString(KEY_COMPAT_CHECKS, v).apply()

    /**
     * Ultimi risultati della prova reale dei metodi (Piano N° 21, fase B), formato di
     * [TrialResultCodec]: solo pacchetti, orari, codici e ms, nel file [diag].
     */
    var trialResultsRaw: String?
        get() = try {
            diag.getString(KEY_TRIAL_RESULTS, null)
        } catch (_: ClassCastException) {
            null
        }
        set(v) = diag.edit().putString(KEY_TRIAL_RESULTS, v).apply()

    /** Generazione della diagnostica, incrementata da [clearDiagnostics] ([DiagGeneration]). */
    val diagGeneration: Int
        get() = diag.getInt(KEY_DIAG_GENERATION, 0)

    /** Profili per dispositivo (Piano N° 10), formato di [DeviceProfileCodec]. */
    var deviceProfilesRaw: String?
        get() = devices.getString(KEY_DEVICE_PROFILES, null)
        set(v) = devices.edit().putString(KEY_DEVICE_PROFILES, v).apply()

    var companionWakeEnabled: Boolean
        get() = devices.getBoolean(KEY_COMPANION_WAKE_ENABLED, false)
        set(v) = devices.edit().putBoolean(KEY_COMPANION_WAKE_ENABLED, v).apply()

    /** «Ricorda il metodo che fa partire la musica per ogni app»: acceso di default. */
    var methodMemory: Boolean
        get() = sp.getBoolean(KEY_METHOD_MEMORY, true)
        set(v) = sp.edit().putBoolean(KEY_METHOD_MEMORY, v).apply()

    /** Righe di «Per funzionare bene» per cui si è già toccato «Concedi» (Piano N° 56), formato di [PermissionRows.writeAsked]. */
    var permAskedRaw: String
        get() = sp.getString(KEY_PERM_ASKED, "") ?: ""
        set(v) = sp.edit().putString(KEY_PERM_ASKED, v).apply()

    /**
     * Pagine scelte per app (Piano N° 33), formato di [BrowserUrlCodec]:
     * chiave delle opzioni per app (app nota, pacchetto personalizzato o
     * pacchetto risolto della predefinita, mai `@default_music_app`).
     * Lettura validata a ogni uso e mai riscritta: intestazione o tipo
     * corrotti = nessuna pagina, righe corrotte scartate da sole.
     * L'indirizzo non si registra e non si mostra fuori dal campo in
     * «App musicale».
     */
    fun browserUrls(): Map<String, String> = try {
        BrowserUrlCodec.parse(urls.getString(KEY_BROWSER_URLS, null))
    } catch (_: ClassCastException) {
        emptyMap()
    }

    /** Pagina attiva per [appKey], validata e normalizzata; null = nessuna (opt-in spento). */
    fun browserUrl(appKey: String): String? = browserUrls()[appKey]

    /**
     * Salva e attiva la pagina di [appKey] conservando le altre (anche di
     * app non installate): false se chiave o indirizzo sono invalidi, se
     * è una chiave nuova oltre il tetto (nessuno sfratto) o se la
     * scrittura sincrona fallisce.
     */
    fun setBrowserUrl(appKey: String, url: String): Boolean {
        val updated = BrowserUrlCodec.put(browserUrls(), appKey, url) ?: return false
        return urls.edit().putString(KEY_BROWSER_URLS, BrowserUrlCodec.write(updated)).commit()
    }

    /** Cancella la pagina di [appKey] (disattiva l'opt-in), altre conservate. */
    fun clearBrowserUrl(appKey: String): Boolean {
        val current = browserUrls()
        if (appKey !in current) return true
        return urls.edit()
            .putString(KEY_BROWSER_URLS, BrowserUrlCodec.write(BrowserUrlCodec.remove(current, appKey)))
            .commit()
    }

    /**
     * «Azzera metodi ricordati, registro e controlli di compatibilità»: registro con la sola
     * riga dell'azzeramento, statistiche, tabella dei controlli e risultati della prova tolti e generazione nuova
     * (il servizio scarta gli eventi in memoria e non apprende dal tentativo in corso).
     * Le pagine scelte (Piano N° 33) non si toccano: sono impostazioni, non diagnostica.
     */
    fun clearDiagnostics(nowWallMs: Long) = diag.edit()
        .putString(KEY_EVENT_LOG, EventLog.write(listOf(LogEvent(nowWallMs, LogType.CLEARED))))
        .remove(KEY_METHOD_STATS)
        .remove(KEY_COMPAT_CHECKS)
        .remove(KEY_TRIAL_RESULTS)
        .putInt(KEY_DIAG_GENERATION, diagGeneration + 1)
        .apply()

    companion object {
        private const val NAME = "alwaysmu"
        /** File delle preferenze di registro, metodi ricordati e generazione, escluso dal backup. */
        const val DIAG_NAME = "alwaysmu_diag"
        /** File dei profili per dispositivo (Piano N° 10), escluso dal backup. */
        const val DEVICES_NAME = "alwaysmu_devices"
        /** File delle pagine scelte (Piano N° 33), escluso da backup e trasferimento. */
        const val URLS_NAME = "alwaysmu_urls"
        const val KEY_BROWSER_URLS = "browser_urls"
        const val KEY_DEVICE_PROFILES = "device_profiles"
        const val KEY_COMPANION_WAKE_ENABLED = "companion_wake_enabled"
        const val KEY_APP = "selected_app"
        const val KEY_CUSTOM_LABEL = "custom_label"
        const val KEY_VOLUME = "volume_percent"
        const val KEY_ENFORCE_VOLUME = "enforce_volume"
        const val KEY_KEEP_AWAKE = "keep_awake"
        const val KEY_ENABLED = "enabled"
        const val KEY_STATUS = "last_status"

        const val KEY_INTERVAL = "interval_seconds"
        const val KEY_OPEN_FIRST = "open_app_first"
        /**
         * Chiavi di versioni precedenti, ancora salvate ma ignorate: «Aspetta la connessione»
         * globale (Piano N° 26, sostituita da [hasOfflineContent] per app), opt-in del feedback e
         * sequenza di successo (Piano N° 67, sostituite da AttemptNotice). Restano per
         * documentare i nomi già usati, così non si riusano con un altro significato.
         */
        const val KEY_NETWORK_AWARE_RETRY = "network_aware_retry"
        const val KEY_SUCCESS_FEEDBACK_ENABLED = "success_feedback_enabled"
        const val KEY_SUCCESS_SEQ = "success_seq"
        const val KEY_GRADUAL_VOLUME_ENABLED = "gradual_volume_enabled"
        const val KEY_LAUNCH_FALLBACK_NOTIFICATION_ENABLED = "launch_fallback_notification_enabled"
        const val KEY_LAUNCH_FALLBACK_LAST_SHOWN_AT = "launch_fallback_last_shown_at"
        const val KEY_HOME_RETURN_ENABLED = "home_return_enabled"
        const val KEY_FIRST_RUN_SETUP_DONE = "first_run_setup_done"
        const val KEY_QUIET_HOURS_ENABLED = "quiet_hours_enabled"
        const val KEY_QUIET_HOURS_START = "quiet_hours_start"
        const val KEY_QUIET_HOURS_END = "quiet_hours_end"
        const val KEY_QUIET_HOURS_DAYS = "quiet_hours_days"
        /** Elenco delle fasce delle ore di silenzio (Piano N° 16), formato AMQH1 ([QuietScheduleCodec]). */
        const val KEY_QUIET_HOURS_WINDOWS = "quiet_hours_windows"
        const val KEY_START_OUTPUT = "start_output"
        const val KEY_LAST_NOISY = "last_noisy_elapsed"
        const val KEY_LAST_NOISY_BOOT = "last_noisy_boot"
        const val KEY_RELAUNCH_FAILURES = "relaunch_failures"
        const val KEY_LAST_RELAUNCH_ATTEMPT = "last_relaunch_attempt_at"
        const val KEY_RELAUNCH_NOTICE_SENT = "relaunch_failure_notice_sent"
        /** Attesa per la rete dopo un fallimento senza Internet (Piano N° 26). */
        const val KEY_RELAUNCH_OFFLINE_UNTIL = "relaunch_offline_until_ms"
        const val KEY_SNOOZE_UNTIL = "snooze_until_elapsed"
        const val KEY_SNOOZE_RECONNECT = "snooze_until_reconnect"
        const val KEY_SNOOZE_AUTO = "snooze_is_auto"
        const val KEY_AUTO_PAUSE_MIN = "auto_pause_minutes"
        const val KEY_SNOOZE_BOOT = "snooze_boot"
        const val KEY_CONNECT_GRACE_S = "connect_grace_seconds"
        const val KEY_PLAY_PAUSE_FALLBACK = "play_pause_fallback_pkgs"
        const val KEY_PLAY_FROM_SEARCH = "play_from_search_pkgs"
        const val KEY_OFFLINE_CONTENT = "offline_content_pkgs"
        const val KEY_NOTIFICATION_PLAY = "notification_play_pkgs"
        const val KEY_EVENT_LOG = "event_log"
        const val KEY_METHOD_STATS = "method_stats"
        const val KEY_COMPAT_CHECKS = "compat_checks"
        const val KEY_TRIAL_RESULTS = "trial_results"
        const val KEY_METHOD_MEMORY = "method_memory"
        const val KEY_DIAG_GENERATION = "diag_generation"
        const val KEY_PERM_ASKED = "perm_asked"
        const val KEY_STARTUP_UPDATE_UNTIL = "startup_update_until_elapsed"
        const val KEY_STARTUP_UPDATE_BOOT = "startup_update_boot"
        const val MIN_INTERVAL_S = 10
        const val MAX_INTERVAL_S = 3600

        /**
         * Copia di [set] con [key] aggiunta ([on]) o tolta: l'insieme restituito da
         * SharedPreferences non va mai modificato.
         */
        fun withPackage(set: Set<String>, key: String, on: Boolean): Set<String> =
            set.toMutableSet().apply { if (on) add(key) else remove(key) }

        /** "45 s", "2 min", "1 min 30 s", "1 h". */
        fun formatInterval(seconds: Int): String {
            val h = seconds / 3600
            val m = (seconds % 3600) / 60
            val sec = seconds % 60
            return listOfNotNull(
                if (h > 0) "$h h" else null,
                if (m > 0) "$m min" else null,
                if (sec > 0) "$sec s" else null,
            ).joinToString(" ")
        }
    }
}
