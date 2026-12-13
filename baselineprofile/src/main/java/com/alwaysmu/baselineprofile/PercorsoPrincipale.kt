package com.alwaysmu.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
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
 * «Dispositivi», apertura della schermata «Dispositivi» e ritorno. Non tocca Avvia/Ferma
 * né cambia impostazioni. Se un elemento non compare (layout diverso), si ferma lì senza
 * far fallire la generazione: il profilo raccoglie comunque l'avvio.
 */
internal fun MacrobenchmarkScope.percorsoPrincipale() {
    device.wait(Until.hasObject(By.res(TARGET_PACKAGE, "statusText")), ATTESA_MS)
    val scroll = device.findObject(By.res(TARGET_PACKAGE, "scroll")) ?: return
    // Margini per non toccare le barre di sistema durante il gesto.
    scroll.setGestureMargin(device.displayWidth / 10)
    var dispositivi = device.findObject(By.res(TARGET_PACKAGE, "devicesButton"))
    var scorrimenti = 0
    while (dispositivi == null && scorrimenti < SCORRIMENTI_MASSIMI) {
        scroll.scroll(Direction.DOWN, 0.8f)
        device.waitForIdle()
        dispositivi = device.findObject(By.res(TARGET_PACKAGE, "devicesButton"))
        scorrimenti++
    }
    if (dispositivi == null) return
    dispositivi.click()
    device.wait(Until.hasObject(By.res(TARGET_PACKAGE, "devicesTitle")), ATTESA_MS)
    device.waitForIdle()
    device.pressBack()
    device.wait(Until.hasObject(By.res(TARGET_PACKAGE, "scroll")), ATTESA_MS)
}
