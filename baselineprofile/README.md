# Modulo `:baselineprofile` (Piano N° 65)

Generatore del Baseline Profile di AlwaysMu e Macrobenchmark dell'avvio a freddo, con le
librerie androidx gratuite (Apache-2.0): plugin `androidx.baselineprofile` 1.3.4,
`androidx.benchmark:benchmark-macro-junit4` 1.3.4, `androidx.test.uiautomator` 2.3.0,
`androidx.test.ext:junit` 1.2.1. Nell'app `androidx.profileinstaller` 1.3.1 installa il
profilo.

Gira **solo con un telefono o un emulatore collegato** (Android 9, API 28, o più): nessun
job della CI lo avvia. Il tipo debug del modulo è spento, quindi `testStandardDebugUnitTest`,
`assembleStandardDebug` e simili non lo compilano nemmeno.

## Cosa contiene

- `BaselineProfileGenerator`: avvio di MainActivity e percorso principale (scorrimento fino
  a «Dispositivi», apertura della schermata e ritorno), in `PercorsoPrincipale.kt`.
- `StartupBenchmark`: avvio a freddo misurato 10 volte con `CompilationMode.None()` (senza
  profilo, il «prima») e con `CompilationMode.Partial(BaselineProfileMode.Require)` (con il
  profilo, il «dopo»).

La copia di prova parte senza impostazioni: alla prima apertura compare la prima configurazione
(Piano N° 57). Il generatore la chiude da solo con «Più tardi»; nel benchmark la prima
iterazione può misurare la guida, quindi lancia prima il generatore o tocca «Più tardi» a mano
sulla copia.

## Comandi sul Pixel

Telefono collegato con il debug USB attivo (`adb devices` lo mostra), schermo sbloccato.
Generatore e benchmark installano e misurano una **copia a parte** di AlwaysMu, con pacchetto
`com.alwaysmu.app.benchmark` (varianti `benchmarkRelease` e `nonMinifiedRelease`): l'app
installata `com.alwaysmu.app`, le sue impostazioni e i profili dei dispositivi non vengono
toccati, e non serve disinstallarla. Nel launcher compare per il tempo delle prove una
seconda icona «AlwaysMu»: è la copia, non va avviata. Dalla cartella della repo:

```
# 1. Misura del «prima» (profilo scritto a mano, oggi in app/src/main/baseline-prof.txt)
./gradlew :baselineprofile:connectedStandardBenchmarkReleaseAndroidTest

# 2. Generazione del profilo (circa 5-10 minuti)
./gradlew :app:generateStandardReleaseBaselineProfile
./gradlew :app:generateCompletaReleaseBaselineProfile

# 3. Misura del «dopo», con il profilo generato
./gradlew :baselineprofile:connectedStandardBenchmarkReleaseAndroidTest
```

Alla fine si toglie la copia con `adb uninstall com.alwaysmu.app.benchmark`.

I risultati del benchmark sono in
`baselineprofile/build/outputs/connected_android_test_additional_output/` (file JSON) e in
riassunto nell'output di Gradle: confrontare `timeToInitialDisplayMs` (mediana) di
`startupSenzaProfilo` e `startupConProfilo`, prima e dopo il passo 2.

## Dove va il profilo

- Generato: `app/src/standardRelease/generated/baselineProfiles/baseline-prof.txt` e
  `app/src/completaRelease/generated/baselineProfiles/baseline-prof.txt` (con il profilo
  d'avvio `startup-prof.txt` accanto). Vanno messi nella repo con un commit.
- Scritto a mano: `app/src/main/baseline-prof.txt` resta finché non c'è un profilo
  generato. Le due liste si sommano nell'APK release. Quando il profilo generato è nella
  repo, il file a mano si può togliere insieme alle sue guardie in
  `scripts/test_baseline_profile.py`.

Il profilo entra solo negli APK release (`assets/dexopt/baseline.prof`); gli APK debug
pubblicati oggi non lo usano. Il tipo release dell'app è firmato con la stessa chiave fissa
delle debug, così le varianti `benchmarkRelease` e `nonMinifiedRelease` create dal plugin si
installano sul telefono, come app a parte (`applicationId` impostato in
`app/build.gradle.kts`, blocco `androidComponents`). Il profilo generato vale per le classi
dell'app, non per il pacchetto: si applica uguale a `com.alwaysmu.app`.
