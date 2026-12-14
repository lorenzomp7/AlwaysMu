package com.alwaysmu.app

/**
 * Esito dell'invio dell'intent di apertura (Piano N° 23): [PI] PendingIntent con
 * opt-in BAL (Android 14+), [DIRECT] `startActivity` diretto (prima di Android 14,
 * oppure riserva da Android 14 dopo un PendingIntent fallito),
 * [FAILED] intent assente o invio rifiutato. [PI] e [DIRECT] dicono solo che
 * l'invio è stato accettato, non che l'app si sia aperta davvero.
 */
enum class LaunchDispatch { PI, DIRECT, FAILED }

/**
 * Strada dell'invio (Piano N° 23), logica pura. Da Android 14 si prova prima il
 * PendingIntent con opt-in BAL. Se la creazione o l'invio lanciano un'eccezione,
 * si usa la riserva startActivity diretta. Prima di Android 14 c'è solo
 * startActivity. Un invio accettato non si ripete mai per l'altra strada.
 */
object LaunchDispatchPolicy {
    /** Prima API con il PendingIntent BAL (Android 14, UPSIDE_DOWN_CAKE). */
    const val PENDING_INTENT_MIN_SDK = 34

    fun dispatch(
        sdkInt: Int,
        sendPendingIntent: () -> Unit,
        startDirect: () -> Unit,
    ): LaunchDispatch {
        if (sdkInt >= PENDING_INTENT_MIN_SDK) {
            try {
                sendPendingIntent()
                return LaunchDispatch.PI
            } catch (_: Exception) {
                // riserva sotto
            }
        }
        return try {
            startDirect()
            LaunchDispatch.DIRECT
        } catch (_: Exception) {
            LaunchDispatch.FAILED
        }
    }
}
