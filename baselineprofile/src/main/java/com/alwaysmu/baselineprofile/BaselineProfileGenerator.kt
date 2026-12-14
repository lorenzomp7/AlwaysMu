package com.alwaysmu.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generatore del Baseline Profile (Piano N° 65): avvio a freddo di MainActivity e percorso
 * principale ([percorsoPrincipale]). Si lancia con
 * `./gradlew :app:generateStandardReleaseBaselineProfile` (o Completa) e un telefono
 * collegato con Android 9+; il profilo va in app/src/<flavor>Release/generated/baselineProfiles/.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() {
        rule.collect(
            packageName = TARGET_PACKAGE,
            // Le stesse regole servono anche come profilo d'avvio (startup profile).
            includeInStartupProfile = true,
        ) {
            pressHome()
            startActivityAndWait()
            percorsoPrincipale()
        }
    }
}
