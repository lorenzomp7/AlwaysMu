plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    // Piano N° 65: consuma il profilo generato da :baselineprofile (solo a mano, con un telefono).
    id("androidx.baselineprofile")
}

android {
    namespace = "com.alwaysmu.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.alwaysmu.app"
        minSdk = 26
        targetSdk = 35
        // Su GitHub Actions il numero di build diventa la versione, così ogni APK aggiorna il precedente.
        val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = build
        versionName = "1.0.$build"
    }

    signingConfigs {
        // Chiave fissa nella repo: tutti gli APK (locali e CI) hanno la stessa firma
        // e si possono installare come aggiornamento senza disinstallare.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildFeatures {
        buildConfig = true
    }

    // standard: senza accesso alle notifiche, si installa senza blocchi di Play Protect.
    // completa: con accesso alle notifiche (play più preciso), Play Protect può bloccarla.
    flavorDimensions += "edition"
    productFlavors {
        create("standard") {
            dimension = "edition"
            buildConfigField("boolean", "HAS_MEDIA_LISTENER", "false")
        }
        create("completa") {
            dimension = "edition"
            versionNameSuffix = "-completa"
            buildConfigField("boolean", "HAS_MEDIA_LISTENER", "true")
        }
    }

    buildTypes {
        release {
            // Piano N° 65: i tipi nonMinifiedRelease e benchmarkRelease che il plugin Baseline
            // Profile copia da release devono potersi installare sul telefono (come app a
            // parte, vedi androidComponents sotto), quindi release usa la stessa chiave fissa
            // delle debug. Dal Piano N° 65 anche gli APK pubblicati nelle release sono questi
            // (non debuggable, stessa firma, quindi si installano sopra le versioni precedenti).
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

// Piano N° 65: Baseline Profile generato dal modulo :baselineprofile. Niente generazione
// automatica in assemble (serve un telefono collegato: la CI non la fa mai). Per ognuno dei
// due flavor il profilo generato va in src/<flavor>Release/generated/baselineProfiles/ e si
// somma alle regole scritte a mano in src/main/baseline-prof.txt.
baselineProfile {
    automaticGenerationDuringBuild = false
    saveInSrc = true
    mergeIntoMain = false
    // Le stesse regole, dette esplicitamente per i due flavor (il generatore è uno solo,
    // dichiarato sotto con baselineProfile(project(":baselineprofile"))).
    variants {
        create("standard") {
            automaticGenerationDuringBuild = false
            saveInSrc = true
        }
        create("completa") {
            automaticGenerationDuringBuild = false
            saveInSrc = true
        }
    }
}

// Piano N° 65: le varianti benchmarkRelease e nonMinifiedRelease create dal plugin si
// installano come app a parte (com.alwaysmu.app.benchmark), accanto a quella vera: niente
// INSTALL_FAILED_VERSION_DOWNGRADE sopra l'APK pubblicato e nessuna disinstallazione che
// cancellerebbe impostazioni e profili dei dispositivi (esclusi dal backup).
androidComponents {
    for (tipo in listOf("benchmarkRelease", "nonMinifiedRelease")) {
        onVariants(selector().withBuildType(tipo)) { variant ->
            variant.applicationId.set("com.alwaysmu.app.benchmark")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    // Piano N° 65: già presente come dipendenza transitiva (appcompat) alla
    // stessa versione 1.3.1; dichiararla esplicita non aggiorna nulla e
    // installa il Baseline Profile (manuale e generato) nelle build release.
    implementation("androidx.profileinstaller:profileinstaller:1.3.1")
    baselineProfile(project(":baselineprofile"))

    testImplementation("junit:junit:4.13.2")
}
