package com.alwaysmu.app

/**
 * Esito dell'invio dell'intent di apertura (Piano N° 23): [PI] PendingIntent con
 * opt-in BAL (Android 14+), [DIRECT] `startActivity` diretto (prima di Android 14),
 * [FAILED] intent assente o invio rifiutato. [PI] e [DIRECT] dicono solo che
 * l'invio è stato accettato, non che l'app si sia aperta davvero.
 */
enum class LaunchDispatch { PI, DIRECT, FAILED }
