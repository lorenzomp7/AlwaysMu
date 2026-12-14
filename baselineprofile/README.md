# Modulo `:baselineprofile` (Piano N° 65)

Generatore del Baseline Profile di AlwaysMu e Macrobenchmark dell'avvio a freddo, con le
librerie androidx gratuite (Apache-2.0): plugin `androidx.baselineprofile` 1.3.4,
`androidx.benchmark:benchmark-macro-junit4` 1.3.4, `androidx.test.uiautomator` 2.3.0,
`androidx.test.ext:junit` 1.2.1. Nell'app `androidx.profileinstaller` 1.3.1 installa il
profilo.

Gira **solo con un telefono o un emulatore collegato** (Android 9, API 28, o più): in CI lo
avvia solo il workflow `baseline-profile.yml` (emulatore, vedi sotto); i job di test e di
pubblicazione non lo toccano. Il tipo debug del modulo è spento, quindi `testStandardDebugUnitTest`,
`assembleStandardDebug` e simili non lo compilano nemmeno.

## Cosa contiene

- `BaselineProfileGenerator`: avvio di MainActivity e percorso principale (scorrimento fino
  a «Dispositivi», apertura della schermata e ritorno), in `PercorsoPrincipale.kt`.
- `StartupBenchmark`: avvio a freddo misurato 10 volte con `CompilationMode.None()` (senza
  profilo, il «prima») e con `CompilationMode.Partial(BaselineProfileMode.Require)` (con il
  profilo, il «dopo»).

La copia di prova parte senza impostazioni: alla prima apertura compare la prima configurazione
(Piano N° 57). Il generatore e il benchmark la chiudono da soli con «Più tardi»
(`chiudiGuidaSePresente`, nel benchmark una volta prima delle misure): nessuna delle 10
iterazioni misura la guida, anche se i test connected disinstallano la copia alla fine.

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

Limite del benchmark: per chiudere la guida si avvia una volta l'app prima delle misure
(`am start` della guida, «Più tardi» e `killProcess`, prima delle misure), quindi la prima
iterazione parte con la cache di sistema già calda e non è un avvio «da zero» in senso stretto.
Con 10 iterazioni e la mediana l'effetto è piccolo; non è corretto nel codice.

## Su GitHub Actions (emulatore)

Il workflow `.github/workflows/baseline-profile.yml` (repo pubblica, gratis) parte sulle pull
request che cambiano `app/**`, `baselineprofile/**`, `scripts/**`, `.github/workflows/**`,
il catalogo Gradle (`*.gradle.kts` nella radice, `gradle/**`) e a mano (`workflow_dispatch`). Non
pubblica nulla (`contents: read`). Su un emulatore API 34 x86_64 esegue gli stessi tre passi
dei comandi sopra, con due argomenti in più: `suppressErrors=EMULATOR` (obbligatorio su
emulatore) ed `enabledRules=Macrobenchmark` (il generatore non gira durante la misura).
`scripts/mediana_avvio.py` confronta la mediana di `timeToInitialDisplayMs` di
`startupConProfilo` prima e dopo e la scrive nel riepilogo della esecuzione. **È la misura
dell'emulatore, non quella del Pixel**: rumorosa, serve solo come controllo; se il tempo non
scende c'è un avviso, non un errore. L'esecuzione dura 40-60 minuti.

Artifact: `baseline-profile` (il profilo generato di standard e completa) e `benchmark-json`
(i JSON del benchmark, `misure/prima` e `misure/dopo`). Il job non può fare commit: scarica
`baseline-profile` e mettilo nei percorsi sotto con un commit. Il «prima» misura il profilo a
mano (`src/main/baseline-prof.txt`), il «dopo» il profilo a mano più quello generato. Il file
di startup (`startup-prof.txt`) non ha effetto senza R8, che qui è spento.

## Dove va il profilo

- Generato: `app/src/standardRelease/generated/baselineProfiles/baseline-prof.txt` e
  `app/src/completaRelease/generated/baselineProfiles/baseline-prof.txt` (con il profilo
  d'avvio `startup-prof.txt` accanto). Vanno messi nella repo con un commit.
- Scritto a mano: `app/src/main/baseline-prof.txt` resta finché non c'è un profilo
  generato. Le due liste si sommano nell'APK release. Quando il profilo generato è nella
  repo, il file a mano si può togliere insieme alle sue guardie in
  `scripts/test_baseline_profile.py`.

Il profilo entra solo negli APK release (`assets/dexopt/baseline.prof`): dal 14/12/2026 le
release pubblicate da `build-apk.yml` sono APK release, quindi il profilo arriva sui
telefoni; gli APK debug non lo usano. Il tipo release dell'app è firmato con la stessa chiave fissa
delle debug, così le varianti `benchmarkRelease` e `nonMinifiedRelease` create dal plugin si
installano sul telefono, come app a parte (`applicationId` impostato in
`app/build.gradle.kts`, blocco `androidComponents`). Il profilo generato vale per le classi
dell'app, non per il pacchetto: si applica uguale a `com.alwaysmu.app`.
