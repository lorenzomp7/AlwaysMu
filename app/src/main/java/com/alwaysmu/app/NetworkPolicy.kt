package com.alwaysmu.app

/**
 * Stato della rete per il retry consapevole della connessione (Piano N° 26):
 * [ONLINE] solo con una rete validata, [OFFLINE] solo quando la rete è certamente assente o
 * senza capacità INTERNET, [UNKNOWN] in tutti gli altri casi (fail-open: non blocca mai l'avvio).
 */
enum class NetworkState { ONLINE, OFFLINE, UNKNOWN }

/**
 * Retry consapevole della rete (Piano N° 26), per app: acceso per tutte le app tranne quelle
 * segnate «Ha contenuti scaricati» ([Prefs.hasOfflineContent], [waitsForNetwork]; la vecchia
 * casella globale `network_aware_retry` non conta più): l'avvio si rimanda solo se la rete è
 * certamente assente ([NetworkState.OFFLINE]) e si ricontrolla subito quando torna
 * ([shouldRecheck]), senza mai azzerare il backoff delle aperture. Senza dipendenze Android, così
 * si può testare sulla JVM: le chiamate Android stanno in `MusicController`.
 */
object NetworkPolicy {

    /**
     * Classifica la rete predefinita dalle sue capacità (null = non leggibili):
     * - nessuna rete attiva → [NetworkState.OFFLINE], anche se il resto non si sa;
     * - una capacità non leggibile → [NetworkState.UNKNOWN] (fail-open);
     * - captive portal → [NetworkState.UNKNOWN], con precedenza sul resto: la rete c'è ma chiede
     *   un accesso, e l'app musicale potrebbe comunque funzionare o sbloccarsi da sola;
     * - senza capacità INTERNET → [NetworkState.OFFLINE];
     * - INTERNET validata dal sistema → [NetworkState.ONLINE];
     * - INTERNET non ancora validata → [NetworkState.UNKNOWN] (fail-open: la validazione può
     *   essere in corso o mancare pur con la rete funzionante).
     */
    fun classify(
        hasActiveNetwork: Boolean,
        hasInternet: Boolean?,
        hasValidated: Boolean?,
        hasCaptivePortal: Boolean?,
    ): NetworkState = when {
        !hasActiveNetwork -> NetworkState.OFFLINE
        hasInternet == null || hasValidated == null || hasCaptivePortal == null -> NetworkState.UNKNOWN
        hasCaptivePortal == true -> NetworkState.UNKNOWN
        hasInternet == false -> NetworkState.OFFLINE
        hasValidated == true -> NetworkState.ONLINE
        else -> NetworkState.UNKNOWN
    }

    /**
     * true se per l'app conviene aspettare la rete prima di aprirla (Piano N° 26): sempre, tranne
     * per un'app che l'utente ha segnato «Ha contenuti scaricati» ([hasOfflineContent]).
     */
    fun waitsForNetwork(hasOfflineContent: Boolean): Boolean = !hasOfflineContent

    /** true se l'avvio va rimandato: solo con l'opt-in [enabled] acceso e la rete certamente assente. */
    fun blocksStart(enabled: Boolean, state: NetworkState): Boolean =
        enabled && state == NetworkState.OFFLINE

    /**
     * true se al ritorno della rete va ricontrollato subito: solo da [NetworkState.OFFLINE] a
     * [NetworkState.ONLINE] ([previous] null = nessuno stato noto, mai un ricontrollo).
     */
    fun shouldRecheck(previous: NetworkState?, current: NetworkState): Boolean =
        previous == NetworkState.OFFLINE && current == NetworkState.ONLINE
}
