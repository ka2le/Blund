package dev.kalle.bedtime

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast

/** Stable library identities. No external files or playback positions enter the folder index. */
internal enum class ListeningApp(val label: String, val packageId: String, val service: String, fingerprint: String) {
    BUDS("Buds", "dev.kalle.podcasts", "PlaybackService",
        "8a5506caab4957074462957e47f354e925ddb3496e0a9c46757015281c1dffa8"),
    READWINGS("Readwings", "dev.kalle.leaf", "BlundService",
        "0ea9999aa96059a4fd19a543b0dc0da759235772b6f5d0c00d5951c167435c89");

    val id = "app:$packageId"
    val show = Show(id, label, emptyList())
    private val certificate = fingerprint.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    fun verified(context: Context) = context.packageManager.hasSigningCertificate(
        packageId, certificate, PackageManager.CERT_INPUT_SHA256)

    fun open(context: Context, repair: Boolean = false) {
        val intent = if (this == READWINGS && repair) {
            Intent("dev.kalle.leaf.OPEN_NARRATION").setClassName(packageId, "$packageId.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else context.packageManager.getLaunchIntentForPackage(packageId)
        if (intent == null || !verified(context) || runCatching { context.startActivity(intent) }.isFailure)
            Toast.makeText(context, unavailable, Toast.LENGTH_LONG).show()
    }

    val unavailable get() = uiText("Install or update $label", "Installera eller uppdatera $label")
    val openLabel get() = uiText("Open $label", "Öppna $label")

    companion object {
        fun from(id: String?) = entries.firstOrNull { it.id == id }

        @Suppress("DEPRECATION")
        fun origin(context: Context, intent: Intent): ListeningApp? {
            if (intent.action != "dev.kalle.bedtime.OPEN_PLAYER") return null
            val sender = runCatching { intent.getParcelableExtra<PendingIntent>("origin")?.creatorPackage }.getOrNull()
            return entries.firstOrNull { it.packageId == sender && it.verified(context) }
        }
    }
}

// These apps own their queues. File counts and season boundaries only exist for local folders.
internal fun SleepSettings.forSource(id: String?) = if (ListeningApp.from(id) == null) this
    else copy(mode = if (enabled) SleepMode.MINUTES else SleepMode.OFF, stopAtSectionEnd = false)
