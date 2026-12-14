package com.alwaysmu.baselineprofile

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Avvio a freddo di AlwaysMu (Piano N° 65), prima e dopo il Baseline Profile:
 * [startupSenzaProfilo] con `CompilationMode.None()` (niente precompilazione) e
 * [startupConProfilo] con `Partial(BaselineProfileMode.Require)` (fallisce se l'APK non
 * contiene il profilo). Confrontare `timeToInitialDisplayMs` dei due risultati.
 * Si lancia con `./gradlew :baselineprofile:connectedStandardBenchmarkReleaseAndroidTest`.
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {

    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun startupSenzaProfilo() = avvioAFreddo(CompilationMode.None())

    @Test
    fun startupConProfilo() = avvioAFreddo(CompilationMode.Partial(BaselineProfileMode.Require))

    private var guidaChiusa = false

    private fun avvioAFreddo(compilationMode: CompilationMode) {
        rule.measureRepeated(
            packageName = TARGET_PACKAGE,
            metrics = listOf(StartupTimingMetric()),
            compilationMode = compilationMode,
            startupMode = StartupMode.COLD,
            iterations = ITERAZIONI,
            setupBlock = {
                // La guida compare solo sulla copia nuova: la si chiude una volta per test, così
                // nessuna delle 10 iterazioni misura anche la prima configurazione.
                if (!guidaChiusa) {
                    startActivityAndWait()
                    chiudiGuidaSePresente()
                    killProcess()
                    guidaChiusa = true
                }
                pressHome()
            },
        ) {
            startActivityAndWait()
        }
    }

    private companion object {
        const val ITERAZIONI = 10
    }
}
