package dev.kalle.bedtime

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class MotionAction(private val labelEn: String, private val detailEn: String) {
    EXTEND_PLAY("Extend/Play", "Extend timer · Resume after timer expiry"),
    PAUSE("Pause", "Pause with motion"),
    RESUME("Resume", "Only after a motion pause"),
    VOLUME_UP("Volume up", "One media-volume step"),
    VOLUME_DOWN("Volume down", "One media-volume step"),
    NEXT("Next", "Next episode"),
    PREVIOUS("Previous", "Restart or previous episode");

    val label: String get() = enumText(labelEn)
    val detail: String get() = enumText(detailEn)
}

enum class MotionConfirmation(private val labelEn: String) {
    TINY("Tiny pulse"), DOUBLE("Double pulse"), LONG("Long pulse"),
    MUTE("Mute for 0.5 s"), NONE("None");

    val label: String get() = enumText(labelEn)
}

data class MotionRule(
    val motion: MotionKind,
    val action: MotionAction = MotionAction.EXTEND_PLAY,
    val confirmation: MotionConfirmation = MotionConfirmation.TINY,
    val enabled: Boolean = true,
)

data class MotionPreferences(
    val enabled: Boolean = true,
    val sensitivity: MotionSensitivity = MotionSensitivity.NORMAL,
    val rules: List<MotionRule> = emptyList(),
    val hours: MotionHours = MotionHours(),
)

/** One app-wide setting. Both Settings entry points edit this exact store. */
class MotionSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("motion-controls", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state = _state.asStateFlow()

    fun update(value: MotionPreferences) {
        val clean = value.copy(rules = value.rules.distinctBy { it.motion },
            hours = MotionHours(value.hours.start.coerceIn(0, 1439), value.hours.end.coerceIn(0, 1439)))
        val rules = JSONArray()
        clean.rules.forEach { rules.put(JSONObject().put("motion", it.motion.name)
            .put("action", it.action.name).put("confirmation", it.confirmation.name).put("enabled", it.enabled)) }
        prefs.edit().putString("settings", JSONObject().put("enabled", clean.enabled)
            .put("sensitivity", clean.sensitivity.name).put("rules", rules)
            .put("nightStart", clean.hours.start).put("nightEnd", clean.hours.end).toString()).apply()
        _state.value = clean
    }

    fun save(original: MotionKind?, rule: MotionRule) {
        val current = _state.value
        val index = current.rules.indexOfFirst { it.motion == original }
        val rules = current.rules.filterNot { it.motion == original || it.motion == rule.motion }.toMutableList()
        rules.add(if (index < 0) rules.size else index.coerceAtMost(rules.size), rule)
        update(current.copy(rules = rules))
    }

    fun remove(motion: MotionKind) = update(_state.value.copy(rules = _state.value.rules.filterNot { it.motion == motion }))

    private fun read(): MotionPreferences = runCatching {
        val json = JSONObject(prefs.getString("settings", null) ?: return MotionPreferences())
        val rules = json.optJSONArray("rules") ?: JSONArray()
        MotionPreferences(json.optBoolean("enabled", true),
            runCatching { MotionSensitivity.valueOf(json.optString("sensitivity")) }.getOrDefault(MotionSensitivity.NORMAL),
            (0 until rules.length()).mapNotNull { index -> runCatching {
                val rule = rules.getJSONObject(index)
                MotionRule(MotionKind.valueOf(rule.getString("motion")), MotionAction.valueOf(rule.getString("action")),
                    MotionConfirmation.valueOf(rule.getString("confirmation")), rule.optBoolean("enabled", true))
            }.getOrNull() }.distinctBy { it.motion },
            MotionHours(json.optInt("nightStart", 22 * 60).coerceIn(0, 1439),
                json.optInt("nightEnd", 8 * 60).coerceIn(0, 1439)))
    }.getOrDefault(MotionPreferences())
}

/** Directional detectors win over a broad library match; simultaneous matches choose one action. */
fun matchingMotionRule(rules: List<MotionRule>, matches: List<MotionMatch>): MotionRule? =
    matches.sortedWith(compareBy<MotionMatch> { it.kind.library }.thenByDescending { it.strength })
        .firstNotNullOfOrNull { match -> rules.firstOrNull { it.enabled && it.motion == match.kind } }
