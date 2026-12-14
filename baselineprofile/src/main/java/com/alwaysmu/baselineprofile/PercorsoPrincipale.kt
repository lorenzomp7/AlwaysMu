package com.alwaysmu.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until

/**
 * Pacchetto dell'app misurata: la copia a parte delle varianti benchmarkRelease e
 * nonMinifiedRelease (app/build.gradle.kts), uguale nei due flavor. L'app installata
 * (com.alwaysmu.app) e le sue impostazioni non vengono toccate.
 */
internal const val TARGET_PACKAGE = "com.alwaysmu.app.benchmark"

private const val ATTESA_MS = 5_000L
private const val SCORRIMENTI_MASSIMI = 12

/**
 * Percorso principale (Piano N° 65): schermata principale aperta, scorrimento fino a
 * «Dispositivi» (aprendo «Avanzate» se serve), apertura della schermata «Dispositivi» e ritorno.
 * Non tocca Avvia/Ferma. Altre impostazioni toccate sulla copia di prova: «Più tardi» nella
 * prima configurazione (Piano N° 57) salva `first_run_setup_done` = true, e il tocco su
 * «Avanzate» salva `section_expanded_service_advanced` = true. Se un elemento non compare
 * (layout diverso), si ferma lì senza far fallire la generazione: il profilo raccoglie comunque
 * l'avvio.
 */
internal fun MacrobenchmarkScope.percorsoPrincipale() {
    chiudiGuidaSePresente()
    device.wait(Until.hasObject(By.res(TARGET_PACKAGE, "statusText")), ATTESA_MS)
    val scroll = device.findObject(By.res(TARGET_PACKAGE, "scroll")) ?: return
    // Margini per non toccare le barre di sistema durante il gesto.
    scroll.setGestureMargin(device.displayWidth / 10)
    // «Dispositivi» sta dentro «Avanzate» (Piano N° 59), ripiegata di default: se dopo lo
    // scorrimento non compare, si tocca una volta «Avanzate» e si riprova.
    var dispositivi = cercaDispositivi(scroll)
    if (dispositivi == null) {
        val avanzate = device.findObject(By.res(TARGET_PACKAGE, "sectionServiceAdvanced")) ?: return
        avanzate.click()
        device.waitForIdle()
        dispositivi = cercaDispositivi(scroll)
    }
    if (dispositivi == null) return
    dispositivi.click()
    device.wait(Until.hasObject(By.res(TARGET_PACKAGE, "devicesTitle")), ATTESA_MS)
    device.waitForIdle()
    device.pressBack()
    device.wait(Until.hasObject(By.res(TARGET_PACKAGE, "scroll")), ATTESA_MS)
}

/**
 * Prima configurazione (Piano N° 57): su una copia nuova compare la guida; si chiude con «Più
 * tardi». Il benchmark la chiude una volta prima delle misure (i test connected disinstallano la
 * copia alla fine, quindi ogni esecuzione riparte senza impostazioni).
 */
internal fun MacrobenchmarkScope.chiudiGuidaSePresente(attesaMs: Long = 2_000L) {
    device.wait(Until.hasObject(By.res(TARGET_PACKAGE, "firstRunLater")), attesaMs)
    device.findObject(By.res(TARGET_PACKAGE, "firstRunLater"))?.click()
    device.waitForIdle()
}

/** Cerca il pulsante «Dispositivi» scorrendo verso il basso fino a [SCORRIMENTI_MASSIMI] volte. */
private fun MacrobenchmarkScope.cercaDispositivi(scroll: UiObject2): UiObject2? {
    var dispositivi = device.findObject(By.res(TARGET_PACKAGE, "devicesButton"))
    var scorrimenti = 0
    while (dispositivi == null && scorrimenti < SCORRIMENTI_MASSIMI) {
        scroll.scroll(Direction.DOWN, 0.8f)
        device.waitForIdle()
        dispositivi = device.findObject(By.res(TARGET_PACKAGE, "devicesButton"))
        scorrimenti++
    }
    return dispositivi
}
