package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Avviso di ripartenza toccabile (Piano N° 39): armamento, matrice, tocco, sincronizzazione. */
class LaunchFallbackPolicyTest {

    private val pkg = "com.spotify.music"

    private fun arm(
        attemptCanOpenApp: Boolean = true,
        backoffCanLaunch: Boolean = true,
        hasPrivilege: Boolean = false,
        dispatch: LaunchDispatch? = null,
        launchIntentPresent: Boolean = true,
        launchRecorded: Boolean = false,
        suppressRearm: Boolean = false,
    ) = LaunchFallbackPolicy.arm(
        attemptSeq = 7,
        pkg = pkg,
        label = "Spotify",
        attemptCanOpenApp = attemptCanOpenApp,
        backoffCanLaunch = backoffCanLaunch,
        hasPrivilege = hasPrivilege,
        dispatch = dispatch,
        launchIntentPresent = launchIntentPresent,
        launchRecorded = launchRecorded,
        suppressRearm = suppressRearm,
    )

    @Test
    fun `costanti timeout finestra e canali`() {
        assertEquals(60_000L, LaunchFallbackPolicy.NOTIFICATION_TIMEOUT_MS)
        assertEquals(10_000L, LaunchFallbackPolicy.TAP_WINDOW_MS)
        // Canale «Avvio» (voce 39); il vecchio «Ripartenza musica» si cancella.
        assertEquals("avvio", LaunchFallbackPolicy.CHANNEL_ID)
        assertEquals("launch_fallback", LaunchFallbackPolicy.LEGACY_CHANNEL_ID)
    }

    @Test
    fun `senza privilegio candidato no privilege legato al tentativo`() {
        val c = arm()
        assertEquals(7, c?.attemptSeq)
        assertEquals(pkg, c?.pkg)
        assertEquals(LaunchFallbackReason.NO_PRIVILEGE, c?.reason)
    }

    @Test
    fun `privilegio con dispatch fallito e intent presente candidato dispatch failed`() {
        val c = arm(
            hasPrivilege = true,
            dispatch = LaunchDispatch.FAILED,
            launchRecorded = true,
        )
        assertEquals(LaunchFallbackReason.DISPATCH_FAILED, c?.reason)
    }

    @Test
    fun `dispatch riuscito nessun candidato`() {
        assertNull(arm(hasPrivilege = true, dispatch = LaunchDispatch.PI, launchRecorded = true))
        assertNull(arm(hasPrivilege = true, dispatch = LaunchDispatch.DIRECT, launchRecorded = true))
    }

    @Test
    fun `intent assente nonostante app apribile escluso per entrambi i motivi`() {
        // Senza privilegio: niente candidato NO_PRIVILEGE, il tocco non
        // farebbe comparire l'intent e prometterebbe un'apertura impossibile.
        assertNull(arm(hasPrivilege = false, launchIntentPresent = false))
        // Simmetrico con privilegio e dispatch fallito registrato.
        assertNull(
            arm(
                hasPrivilege = true,
                dispatch = LaunchDispatch.FAILED,
                launchIntentPresent = false,
                launchRecorded = true,
            ),
        )
    }

    @Test
    fun `invio non registrato nel budget non e un dispatch fallito`() {
        assertNull(
            arm(hasPrivilege = true, dispatch = LaunchDispatch.FAILED, launchRecorded = false),
        )
    }

    @Test
    fun `app non apribile o backoff chiuso nessun candidato`() {
        assertNull(arm(attemptCanOpenApp = false))
        assertNull(arm(backoffCanLaunch = false))
        assertNull(
            arm(
                attemptCanOpenApp = false,
                hasPrivilege = true,
                dispatch = LaunchDispatch.FAILED,
                launchRecorded = true,
            ),
        )
        assertNull(
            arm(
                backoffCanLaunch = false,
                hasPrivilege = true,
                dispatch = LaunchDispatch.FAILED,
                launchRecorded = true,
            ),
        )
    }

    @Test
    fun `finestra del tocco scaduta nello stesso tentativo nessuna ri-notifica`() {
        assertNull(arm(suppressRearm = true))
    }

    private fun present(
        candidate: LaunchFallbackPolicy.Candidate? = arm(),
        currentAttemptSeq: Int = 7,
        resultNoMusic: Boolean = true,
        musicPlayingOrStarting: Boolean = false,
        serviceEnabled: Boolean = true,
        inCall: Boolean = false,
        quiet: Boolean = false,
        snoozed: Boolean = false,
        askWaitingOrDeclined: Boolean = false,
        outputAllow: Boolean = true,
        sessionErrorBlocking: Boolean = false,
        episodeAlreadyPresented: Boolean = false,
        notificationsEnabled: Boolean = true,
    ) = LaunchFallbackPolicy.shouldPresent(
        candidate = candidate,
        currentAttemptSeq = currentAttemptSeq,
        resultNoMusic = resultNoMusic,
        musicPlayingOrStarting = musicPlayingOrStarting,
        serviceEnabled = serviceEnabled,
        inCall = inCall,
        quiet = quiet,
        snoozed = snoozed,
        askWaitingOrDeclined = askWaitingOrDeclined,
        outputAllow = outputAllow,
        sessionErrorBlocking = sessionErrorBlocking,
        episodeAlreadyPresented = episodeAlreadyPresented,
        notificationsEnabled = notificationsEnabled,
    )

    @Test
    fun `matrice tutte le guardie aperte presenta`() {
        assertEquals(LaunchFallbackDecision.PRESENT, present())
        assertEquals(
            LaunchFallbackDecision.PRESENT,
            present(
                candidate = arm(
                    hasPrivilege = true,
                    dispatch = LaunchDispatch.FAILED,
                    launchRecorded = true,
                ),
            ),
        )
    }

    @Test
    fun `matrice ogni guardia chiusa blocca`() {
        val blocked = LaunchFallbackDecision.BLOCKED
        assertEquals(blocked, present(candidate = null))
        assertEquals(blocked, present(currentAttemptSeq = 8))
        assertEquals(blocked, present(resultNoMusic = false))
        assertEquals(blocked, present(musicPlayingOrStarting = true))
        assertEquals(blocked, present(serviceEnabled = false))
        assertEquals(blocked, present(inCall = true))
        assertEquals(blocked, present(quiet = true))
        assertEquals(blocked, present(snoozed = true))
        assertEquals(blocked, present(askWaitingOrDeclined = true))
        assertEquals(blocked, present(outputAllow = false))
        assertEquals(blocked, present(sessionErrorBlocking = true))
        assertEquals(blocked, present(episodeAlreadyPresented = true))
    }

    @Test
    fun `notifica dei fallimenti non sopprime piu l avviso`() {
        // Decisione 3: l'avviso esce anche quando esce la notifica dei 5 fallimenti.
        assertEquals(LaunchFallbackDecision.PRESENT, present())
        assertTrue(LaunchFallbackDecision.values().none { it.name.contains("FAILURE") })
    }

    @Test
    fun `notifiche spente solo se tutto il resto consente`() {
        assertEquals(
            LaunchFallbackDecision.NOTIFICATIONS_OFF,
            present(notificationsEnabled = false),
        )
        assertEquals(
            LaunchFallbackDecision.BLOCKED,
            present(notificationsEnabled = false, inCall = true),
        )
    }

    private val t0 = 1_000_000L

    @Test
    fun `tocco apre l app solo con tutte le guardie aperte`() {
        fun tap(
            service: Boolean = true,
            call: Boolean = false,
            snoozed: Boolean = false,
            quiet: Boolean = false,
            p: String? = pkg,
        ) = LaunchFallbackPolicy.tapOpensApp(service, call, snoozed, quiet, p)
        assertTrue(tap())
        assertFalse(tap(service = false))
        assertFalse(tap(call = true))
        assertFalse(tap(snoozed = true))
        assertFalse(tap(quiet = true))
        assertFalse(tap(p = null))
        assertFalse(tap(p = ""))
        assertFalse(tap(p = "non valido!"))
    }

    @Test
    fun `tapOpened indipendente dal backoff e legato al pacchetto`() {
        val until = t0 + LaunchFallbackPolicy.TAP_WINDOW_MS
        assertTrue(LaunchFallbackPolicy.tapOpened(until, pkg, pkg, t0))
        assertTrue(LaunchFallbackPolicy.tapOpened(until, pkg, pkg, until - 1))
        // Fine finestra esclusa.
        assertFalse(LaunchFallbackPolicy.tapOpened(until, pkg, pkg, until))
        assertFalse(LaunchFallbackPolicy.tapOpened(0L, pkg, pkg, t0))
        // Pacchetto diverso o vuoto.
        assertFalse(LaunchFallbackPolicy.tapOpened(until, pkg, "com.altra.app", t0))
        assertFalse(LaunchFallbackPolicy.tapOpened(until, "", "", t0))
        assertFalse(LaunchFallbackPolicy.tapOpened(until, "", pkg, t0))
    }

    @Test
    fun `parseDispatch e tapArmsWindow`() {
        assertEquals(LaunchDispatch.PI, LaunchFallbackPolicy.parseDispatch("PI"))
        assertEquals(LaunchDispatch.DIRECT, LaunchFallbackPolicy.parseDispatch("DIRECT"))
        assertEquals(LaunchDispatch.FAILED, LaunchFallbackPolicy.parseDispatch("FAILED"))
        assertNull(LaunchFallbackPolicy.parseDispatch(null))
        assertNull(LaunchFallbackPolicy.parseDispatch(""))
        assertNull(LaunchFallbackPolicy.parseDispatch("pi"))
        assertNull(LaunchFallbackPolicy.parseDispatch("altro"))
        assertTrue(LaunchFallbackPolicy.tapArmsWindow(true, LaunchDispatch.PI))
        assertTrue(LaunchFallbackPolicy.tapArmsWindow(true, LaunchDispatch.DIRECT))
        assertFalse(LaunchFallbackPolicy.tapArmsWindow(true, LaunchDispatch.FAILED))
        assertFalse(LaunchFallbackPolicy.tapArmsWindow(true, null))
        assertFalse(LaunchFallbackPolicy.tapArmsWindow(false, LaunchDispatch.PI))
    }

    private fun sync(
        episodeId: Long = 5L,
        presentedAt: Long = t0,
        tapUntil: Long = 0L,
        now: Long = t0 + 1_000L,
        service: Boolean = true,
        call: Boolean = false,
        quiet: Boolean = false,
        snoozed: Boolean = false,
        playing: Boolean = false,
        outputAllowed: Boolean = true,
    ) = LaunchFallbackPolicy.syncAction(
        episodeId, presentedAt, tapUntil, now, service, call, quiet, snoozed, playing,
        outputAllowed,
    )

    @Test
    fun `sync musica in riproduzione cancella subito`() {
        assertEquals(LaunchFallbackSync.CLEAR, sync(playing = true))
    }

    @Test
    fun `sync sessanta secondi scade anche con musica`() {
        assertEquals(LaunchFallbackSync.NONE, sync(now = t0 + 59_999L))
        assertEquals(LaunchFallbackSync.TIMEOUT, sync(now = t0 + 60_000L))
        assertEquals(LaunchFallbackSync.TIMEOUT, sync(now = t0 + 60_000L, playing = true))
    }

    @Test
    fun `sync chiamata silenzio pausa servizio fermo cancellano`() {
        assertEquals(LaunchFallbackSync.CLEAR, sync(call = true))
        assertEquals(LaunchFallbackSync.CLEAR, sync(quiet = true))
        assertEquals(LaunchFallbackSync.CLEAR, sync(snoozed = true))
        assertEquals(LaunchFallbackSync.CLEAR, sync(service = false))
        assertEquals(LaunchFallbackSync.NONE, sync())
    }

    @Test
    fun `sync uscita non ammessa toglie la notifica`() {
        // Cuffie staccate entro i 60 s: la notifica si toglie.
        assertEquals(LaunchFallbackSync.CLEAR, sync(outputAllowed = false))
        // La scadenza resta prioritaria.
        assertEquals(
            LaunchFallbackSync.TIMEOUT,
            sync(outputAllowed = false, now = t0 + 60_000L),
        )
    }

    @Test
    fun `fascia attiva ma ignorata dal dispositivo il tocco apre`() {
        assertFalse(LaunchFallbackPolicy.tapQuiet(bandActive = true, deviceIgnores = true))
        assertTrue(LaunchFallbackPolicy.tapQuiet(bandActive = true, deviceIgnores = false))
        assertFalse(LaunchFallbackPolicy.tapQuiet(bandActive = false, deviceIgnores = false))
        assertFalse(LaunchFallbackPolicy.tapQuiet(bandActive = false, deviceIgnores = true))
        assertTrue(
            LaunchFallbackPolicy.tapOpensApp(
                serviceEnabled = true, inCall = false, snoozed = false,
                quiet = LaunchFallbackPolicy.tapQuiet(true, true), pkg = pkg,
            ),
        )
        assertFalse(
            LaunchFallbackPolicy.tapOpensApp(
                serviceEnabled = true, inCall = false, snoozed = false,
                quiet = LaunchFallbackPolicy.tapQuiet(true, false), pkg = pkg,
            ),
        )
    }

    @Test
    fun `passo di apertura tocco backoff e privilegio`() {
        fun step(
            tap: Boolean = false,
            canOpen: Boolean = true,
            backoff: Boolean = true,
            other: Boolean = false,
        ) = LaunchFallbackPolicy.openStep(tap, canOpen, backoff, other)
        // Il tocco già aperto vince sul backoff chiuso.
        assertEquals(LaunchOpenStep.TAP_ALREADY_OPEN, step(tap = true, backoff = false))
        assertEquals(LaunchOpenStep.TAP_ALREADY_OPEN, step(tap = true, other = true))
        // Finestra attiva ma altro pacchetto (tap = false) e nessun altro privilegio.
        assertEquals(LaunchOpenStep.NO_PRIVILEGE, step(tap = false))
        assertEquals(LaunchOpenStep.LAUNCH, step(other = true))
        assertEquals(LaunchOpenStep.BACKOFF, step(backoff = false, other = true))
        assertEquals(LaunchOpenStep.BACKOFF, step(backoff = false))
        assertEquals(LaunchOpenStep.NOT_OPENABLE, step(tap = true, canOpen = false, other = true))
    }

    @Test
    fun `secondo tocco con episodio consumato non e valido`() {
        val now = t0 + 1_000L
        assertTrue(LaunchFallbackPolicy.tapEpisodeValid(5L, 5L, t0, now))
        // Episodio già consumato (id corrente 0): il secondo tocco non tocca la finestra.
        assertFalse(LaunchFallbackPolicy.tapEpisodeValid(5L, 0L, 0L, now))
        assertFalse(LaunchFallbackPolicy.tapEpisodeValid(0L, 0L, 0L, now))
        assertFalse(LaunchFallbackPolicy.tapEpisodeValid(-1L, 5L, t0, now))
        assertFalse(LaunchFallbackPolicy.tapEpisodeValid(4L, 5L, t0, now))
        assertFalse(LaunchFallbackPolicy.tapEpisodeValid(5L, 5L, t0, t0 + 60_000L))
    }

    @Test
    fun `sync niente episodio ne finestra non fa nulla`() {
        assertEquals(
            LaunchFallbackSync.NONE,
            sync(episodeId = 0L, presentedAt = 0L, tapUntil = 0L, playing = true, call = true),
        )
        // Solo la finestra del tocco: musica la cancella, nessun timeout.
        assertEquals(
            LaunchFallbackSync.CLEAR,
            sync(episodeId = 0L, presentedAt = 0L, tapUntil = t0 + 5_000L, playing = true),
        )
        assertEquals(
            LaunchFallbackSync.NONE,
            sync(episodeId = 0L, presentedAt = 0L, tapUntil = t0 + 5_000L, now = t0 + 900_000L),
        )
    }

    @Test
    fun `finestra del tocco dieci secondi fine esclusa`() {
        assertFalse(LaunchFallbackPolicy.tapWindowActive(0L, 1_000L))
        assertTrue(LaunchFallbackPolicy.tapWindowActive(11_000L, 1_000L))
        assertTrue(LaunchFallbackPolicy.tapWindowActive(11_000L, 10_999L))
        assertFalse(LaunchFallbackPolicy.tapWindowActive(11_000L, 11_000L))
        assertFalse(LaunchFallbackPolicy.tapWindowActive(11_000L, 20_000L))
    }

    @Test
    fun `episodio scade dopo sessanta secondi`() {
        assertFalse(LaunchFallbackPolicy.episodeExpired(0L, 100_000L))
        assertFalse(LaunchFallbackPolicy.episodeExpired(1_000L, 60_999L))
        assertTrue(LaunchFallbackPolicy.episodeExpired(1_000L, 61_000L))
        assertTrue(LaunchFallbackPolicy.episodeExpired(1_000L, 600_000L))
    }
}
