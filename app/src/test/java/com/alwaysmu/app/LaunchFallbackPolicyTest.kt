package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Avviso di ripartenza toccabile (Piano N° 39): armamento, matrice, cooldown, finestra. */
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
    fun `costanti timeout finestra cooldown`() {
        assertEquals(60_000L, LaunchFallbackPolicy.NOTIFICATION_TIMEOUT_MS)
        assertEquals(10_000L, LaunchFallbackPolicy.TAP_WINDOW_MS)
        assertEquals(30 * 60_000L, LaunchFallbackPolicy.COOLDOWN_MS)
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
        optInEnabled: Boolean = true,
        serviceEnabled: Boolean = true,
        inCall: Boolean = false,
        quiet: Boolean = false,
        snoozed: Boolean = false,
        askWaitingOrDeclined: Boolean = false,
        outputAllow: Boolean = true,
        sessionErrorBlocking: Boolean = false,
        episodeAlreadyPresented: Boolean = false,
        failureNoticeShownThisFinish: Boolean = false,
        cooldownActive: Boolean = false,
        notificationsEnabled: Boolean = true,
    ) = LaunchFallbackPolicy.shouldPresent(
        candidate = candidate,
        currentAttemptSeq = currentAttemptSeq,
        resultNoMusic = resultNoMusic,
        musicPlayingOrStarting = musicPlayingOrStarting,
        optInEnabled = optInEnabled,
        serviceEnabled = serviceEnabled,
        inCall = inCall,
        quiet = quiet,
        snoozed = snoozed,
        askWaitingOrDeclined = askWaitingOrDeclined,
        outputAllow = outputAllow,
        sessionErrorBlocking = sessionErrorBlocking,
        episodeAlreadyPresented = episodeAlreadyPresented,
        failureNoticeShownThisFinish = failureNoticeShownThisFinish,
        cooldownActive = cooldownActive,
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
        assertEquals(blocked, present(optInEnabled = false))
        assertEquals(blocked, present(serviceEnabled = false))
        assertEquals(blocked, present(inCall = true))
        assertEquals(blocked, present(quiet = true))
        assertEquals(blocked, present(snoozed = true))
        assertEquals(blocked, present(askWaitingOrDeclined = true))
        assertEquals(blocked, present(outputAllow = false))
        assertEquals(blocked, present(sessionErrorBlocking = true))
        assertEquals(blocked, present(episodeAlreadyPresented = true))
        assertEquals(blocked, present(cooldownActive = true))
    }

    @Test
    fun `notifica fallimenti stessa fine tentativo sopprime senza cooldown`() {
        assertEquals(
            LaunchFallbackDecision.SUPPRESSED_BY_FAILURE_NOTICE,
            present(failureNoticeShownThisFinish = true),
        )
        // Anche con le notifiche spente la soppressione vince: nessuna riga NONOTIF.
        assertEquals(
            LaunchFallbackDecision.SUPPRESSED_BY_FAILURE_NOTICE,
            present(failureNoticeShownThisFinish = true, notificationsEnabled = false),
        )
        // Ma una guardia chiusa resta un blocco semplice.
        assertEquals(
            LaunchFallbackDecision.BLOCKED,
            present(failureNoticeShownThisFinish = true, optInEnabled = false),
        )
    }

    @Test
    fun `notifiche spente solo se tutto il resto consente`() {
        assertEquals(
            LaunchFallbackDecision.NOTIFICATIONS_OFF,
            present(notificationsEnabled = false),
        )
        // Cooldown attivo: soppresso senza riga, anche con notifiche spente.
        assertEquals(
            LaunchFallbackDecision.BLOCKED,
            present(notificationsEnabled = false, cooldownActive = true),
        )
        assertEquals(
            LaunchFallbackDecision.BLOCKED,
            present(notificationsEnabled = false, inCall = true),
        )
    }

    @Test
    fun `cooldown mezzora dall ultima presentazione`() {
        val t0 = 1_700_000_000_000L
        assertFalse(LaunchFallbackPolicy.cooldownActive(0L, t0))
        assertFalse(LaunchFallbackPolicy.cooldownActive(-5L, t0))
        assertTrue(LaunchFallbackPolicy.cooldownActive(t0, t0))
        assertTrue(LaunchFallbackPolicy.cooldownActive(t0, t0 + LaunchFallbackPolicy.COOLDOWN_MS - 1))
        assertFalse(LaunchFallbackPolicy.cooldownActive(t0, t0 + LaunchFallbackPolicy.COOLDOWN_MS))
        assertFalse(LaunchFallbackPolicy.cooldownActive(t0, t0 + LaunchFallbackPolicy.COOLDOWN_MS + 1))
    }

    @Test
    fun `cooldown orologio indietro e valore corrotto nel futuro`() {
        val t0 = 1_700_000_000_000L
        // Ultima presentazione nel futuro entro il cooldown: sopprime.
        assertTrue(LaunchFallbackPolicy.cooldownActive(t0 + 60_000L, t0))
        assertTrue(
            LaunchFallbackPolicy.cooldownActive(t0 + LaunchFallbackPolicy.COOLDOWN_MS, t0),
        )
        // Oltre il cooldown nel futuro: corrotto, non blocca per sempre.
        assertFalse(
            LaunchFallbackPolicy.cooldownActive(t0 + LaunchFallbackPolicy.COOLDOWN_MS + 1, t0),
        )
        assertFalse(LaunchFallbackPolicy.cooldownActive(Long.MAX_VALUE, t0))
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
