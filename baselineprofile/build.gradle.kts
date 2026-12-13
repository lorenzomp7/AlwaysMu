// Piano N° 65: generatore del Baseline Profile e Macrobenchmark dell'avvio a freddo.
// Gira solo su un telefono o emulatore collegato (API 28+), con i comandi di
// baselineprofile/README.md: mai nei job della CI (testStandardDebugUnitTest,
// assembleStandardDebug), che questo modulo non tocca.
plugins {
    id("com.android.test")
    id("org.jetbrains.kotlin.android")
    id("androidx.baselineprofile")
}

android {
    namespace = "com.alwaysmu.baselineprofile"
    compileSdk = 35

    defaultConfig {
        // La generazione del profilo richiede Android 9 (API 28) o un telefono con root.
        minSdk = 28
        targetSdk = 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    targetProjectPath = ":app"

    // Stessi flavor dell'app: una variante del generatore per standard e una per completa.
    flavorDimensions += "edition"
    productFlavors {
        create("standard") { dimension = "edition" }
        create("completa") { dimension = "edition" }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

// Generatore e benchmark sui dispositivi collegati (niente dispositivi gestiti da Gradle).
baselineProfile {
    useConnectedDevices = true
}

androidComponents {
    // Il tipo debug non serve (il plugin usa nonMinifiedRelease e benchmarkRelease): spento,
    // così assembleStandardDebug e assembleCompletaDebug della CI non compilano questo modulo.
    beforeVariants(selector().withBuildType("debug")) { variant ->
        variant.enable = false
    }
}

dependencies {
    // androidx, gratuite, Apache-2.0. benchmark-macro-junit4 alla stessa versione del plugin.
    implementation("androidx.benchmark:benchmark-macro-junit4:1.3.4")
    implementation("androidx.test.ext:junit:1.2.1")
    implementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
