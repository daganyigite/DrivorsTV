package com.rodrigue.drivorstv

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent

/**
 * Bouton Accueil -> Drivors TV.
 * Google TV ne laisse pas un autre lanceur prendre le bouton Accueil. Ce service voit seulement
 * quand l'écran d'accueil Google s'ouvre (rien d'autre : il est limité à ces applis-là) et
 * ramène aussitôt sur Drivors TV, si l'option est activée dans les Réglages rapides.
 */
class HomeRedirectService : AccessibilityService() {

    /**
     * Allumage de la télé : l'accueil Google s'affiche AVANT que ce service démarre, donc on ne le
     * voit pas s'ouvrir et la télé restait sur Google TV. Dès que le service est prêt après
     * l'allumage, on ouvre Drivors TV directement (seulement juste après l'allumage, pour ne
     * jamais passer devant un film si le service redémarre plus tard).
     */
    override fun onServiceConnected() {
        super.onServiceConnected()
        if (SystemClock.elapsedRealtime() < 5 * 60_000L) openDrivors()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg !in GOOGLE_HOMES) return
        openDrivors()
    }

    private fun openDrivors() {
        if (!getSharedPreferences("drivors", MODE_PRIVATE).getBoolean(PREF, false)) return
        try {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            )
        } catch (_: Exception) {}
    }

    override fun onInterrupt() {}

    companion object {
        const val PREF = "home_lock"
        val GOOGLE_HOMES = setOf(
            "com.google.android.apps.tv.launcherx",
            "com.google.android.tvlauncher",
            "com.google.android.leanbacklauncher"
        )
    }
}
