plugins {
    id("com.android.application") version "8.7.3" apply false
    id("com.android.test") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    // Piano N° 65: plugin Baseline Profile (androidx, Apache-2.0), stessa versione di
    // benchmark-macro-junit4 nel modulo :baselineprofile. La 1.3.x funziona con AGP 8.x e
    // Kotlin 2.0; la 1.4 richiede di più.
    id("androidx.baselineprofile") version "1.3.4" apply false
}
