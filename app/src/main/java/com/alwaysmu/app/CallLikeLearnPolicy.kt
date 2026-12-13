package com.alwaysmu.app

/**
 * Auto-apprendimento «apri prima l'app» (Piano N° 24): se a musica partita l'audio esce come
 * una chiamata (Bluetooth HFP/SCO, [MusicController.isCallLikeAudio]) e non c'è una chiamata
 * vera, sul dispositivo Bluetooth attivo la prossima volta AlwaysMu apre prima l'app.
 * Si impara solo se l'utente non ha ancora scelto nulla per quel dispositivo
 * ([profileOpenFirst] null): una scelta manuale («sì» o «no») non si sovrascrive mai, e dopo
 * l'apprendimento il valore è true, quindi l'avviso esce una volta sola.
 */
object CallLikeLearnPolicy {

    fun decide(
        callLikeAudio: Boolean,
        inCall: Boolean,
        kind: DeviceKind?,
        profileOpenFirst: Boolean?,
    ): Boolean = callLikeAudio && !inCall && kind == DeviceKind.BLUETOOTH && profileOpenFirst == null
}
