package com.alwaysmu.app

/** Riconosce audio media e giochi senza confonderlo con una sessione musicale attribuita. */
object PlaybackUsagePolicy {
    // Copie di AudioAttributes.USAGE_* per mantenere la policy testabile sulla JVM.
    const val USAGE_MEDIA = 1
    const val USAGE_VOICE_COMMUNICATION = 2
    const val USAGE_ALARM = 4
    const val USAGE_GAME = 14

    fun blocksMusicStart(usages: Collection<Int>, standardFlavor: Boolean): Boolean =
        standardFlavor && usages.any { it == USAGE_MEDIA || it == USAGE_GAME }

    fun isUnattributedPlayback(relevantPlayback: Boolean, phase: PlaybackPhase): Boolean =
        relevantPlayback && phase == PlaybackPhase.STOPPED
}
