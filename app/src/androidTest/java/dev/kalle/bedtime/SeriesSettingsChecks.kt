package dev.kalle.bedtime

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal fun runSeriesSettingsChecks(context: Context, results: MutableList<String>) {
    val existing = JSONObject().put("id", "existing-series").put("name", "Existing")
        .put("tracks", JSONArray())
    File(context.filesDir, "library.json").writeText(JSONArray().put(existing).toString())
    val library = Library(context)
    library.quietEnabled = false
    library.quietOutputPercent = 7
    library.levelingStrength = 62
    val original = AudioSettings(false, 7, 62)
    check(library.audio("existing-series") == original)
    library.saveDefaultAudio(AudioSettings(true, 3, 21))
    val reopened = Library(context)
    check(reopened.audio("existing-series") == original)
    check(reopened.audio("new-series") == AudioSettings(true, 3, 21))
    reopened.saveAudio("new-series", AudioSettings(true, 12, 90))
    check(Library(context).audio("existing-series") == original)
    check(Library(context).audio("new-series") == AudioSettings(true, 12, 90))
    results += "Legacy audio migrates without changing existing series when defaults change; new defaults and overrides persist independently"
}
