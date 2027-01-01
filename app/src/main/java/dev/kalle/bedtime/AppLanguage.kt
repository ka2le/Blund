package dev.kalle.bedtime

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import java.util.Locale

/** A process-wide preference, independent of the phone language and content settings. */
internal object AppLanguage {
    private const val KEY = "language"
    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences("interface", Context.MODE_PRIVATE)

    private var savedSwedish by mutableStateOf(false)
    var previewSwedish by mutableStateOf<Boolean?>(null)
    val swedish get() = previewSwedish ?: savedSwedish
    val locale: Locale get() = if (swedish) Locale.forLanguageTag("sv-SE") else Locale.ENGLISH

    fun load(context: Context) {
        restore(preferences(context).getString(KEY, null))
    }

    internal fun restore(code: String?) {
        savedSwedish = code == "sv"
    }

    fun select(context: Context, useSwedish: Boolean) {
        preferences(context).edit().putString(KEY, if (useSwedish) "sv" else "en").apply()
        savedSwedish = useSwedish
    }
}

internal fun uiText(english: String, svenska: String) =
    if (AppLanguage.swedish) svenska else english

@Composable
internal fun LanguageChoice(modifier: Modifier = Modifier, enabled: Boolean, onSelect: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val swedish = AppLanguage.swedish
    Box(modifier) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .clickable(enabled = enabled, role = Role.Button) { open = true },
            verticalAlignment = Alignment.CenterVertically) {
            Text(uiText("App language", "Appspråk"), Modifier.weight(1f).padding(end = 12.dp))
            Text(if (swedish) "Svenska ▾" else "English ▾", color = MaterialTheme.colorScheme.primary)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Column(Modifier.selectableGroup()) {
                listOf(false, true).forEach { sv ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .selectable(selected = swedish == sv, role = Role.RadioButton) {
                            onSelect(sv)
                            open = false
                        }.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = swedish == sv, onClick = null)
                        Text(if (sv) "Svenska" else "English", Modifier.padding(start = 12.dp))
                    }
                }
            }
        }
    }
}

// Resolve enum captions on each read so a switch also updates existing objects.
internal fun enumText(english: String): String = if (!AppLanguage.swedish) english else when (english) {
    "Off" -> "Av"
    "Minutes" -> "Minuter"
    "Episodes" -> "Avsnitt"
    "Whichever comes first" -> "Det som inträffar först"
    "Whichever comes last" -> "Det som inträffar sist"
    "Shake" -> "Skaka"
    "Shake the phone, then let it settle." -> "Skaka telefonen och håll den sedan stilla."
    "Chop" -> "Hugg"
    "Make a sharp diagonal chopping movement, then stop." -> "Gör en snabb diagonal huggrörelse och stanna."
    "Wrist twist" -> "Vrid handleden"
    "Twist your wrist sharply, then return and stop." -> "Vrid handleden snabbt, vrid tillbaka och stanna."
    "Scoop" -> "Skopa"
    "Make a diagonal scooping movement." -> "Gör en diagonal skoprörelse."
    "Pick up" -> "Lyft"
    "Lift the phone. This broad detector can also match other movements." -> "Lyft telefonen. Även andra rörelser kan ge utslag."
    "Flip face up" -> "Vänd skärmen uppåt"
    "Turn the screen to face up." -> "Vänd telefonen så att skärmen är uppåt."
    "Flip face down" -> "Vänd skärmen nedåt"
    "Hold the screen nearly flat, facing down, for ¼ second." -> "Håll skärmen nästan vågrätt nedåt i ¼ sekund."
    "Rock forward" -> "Vicka framåt"
    "Rotate positively around the phone’s short axis." -> "Vrid i positiv riktning runt telefonens korta axel."
    "Rock backward" -> "Vicka bakåt"
    "Rotate negatively around the phone’s short axis." -> "Vrid i negativ riktning runt telefonens korta axel."
    "Tilt left edge" -> "Luta vänster kant"
    "Rotate positively around the phone’s long axis." -> "Vrid i positiv riktning runt telefonens långa axel."
    "Tilt right edge" -> "Luta höger kant"
    "Rotate negatively around the phone’s long axis." -> "Vrid i negativ riktning runt telefonens långa axel."
    "Turn counterclockwise" -> "Vrid moturs"
    "Sweep the camera end counterclockwise in the screen’s plane." -> "Svep kameraänden moturs i skärmens plan."
    "Turn clockwise" -> "Vrid medurs"
    "Sweep the camera end clockwise in the screen’s plane." -> "Svep kameraänden medurs i skärmens plan."
    "Side-to-side swing" -> "Svep i sidled"
    "Hold near the charging port and sweep the camera end left–right in the screen’s plane." -> "Håll nära ladduttaget och svep kameraänden åt vänster och höger i skärmens plan."
    "Forward–back rock" -> "Vicka fram och tillbaka"
    "Tip the camera end toward and away from you." -> "Luta kameraänden mot dig och sedan bort från dig."
    "Long-axis twist" -> "Vrid runt långaxeln"
    "Turn the left and right edges alternately toward you." -> "Vrid omväxlande vänster och höger kant mot dig."
    "Sideways shake" -> "Skaka i sidled"
    "Slide the whole phone between its left and right edges." -> "För hela telefonen i sidled fram och tillbaka."
    "Lengthwise shake" -> "Skaka på längden"
    "Move the whole phone between its charging and camera ends." -> "För hela telefonen fram och tillbaka i längdriktningen."
    "Toward–away shake" -> "Skaka mot dig och bort"
    "Move the whole phone perpendicular to its screen." -> "För hela telefonen vinkelrätt mot skärmen."
    "Gentle" -> "Lätt"
    "Normal" -> "Normal"
    "Firm" -> "Kraftig"
    "Extend/Play" -> "Förläng/spela"
    "Extend timer · Resume after timer expiry" -> "Förläng timern · fortsätt när tiden har gått ut"
    "Pause" -> "Pausa"
    "Pause with motion" -> "Pausa med en rörelse"
    "Resume" -> "Fortsätt"
    "Only after a motion pause" -> "Bara efter paus med rörelse"
    "Volume up" -> "Höj volymen"
    "One media-volume step" -> "Ett steg i medievolymen"
    "Volume down" -> "Sänk volymen"
    "Next" -> "Nästa"
    "Next episode" -> "Nästa avsnitt"
    "Previous" -> "Föregående"
    "Restart or previous episode" -> "Börja om eller spela föregående avsnitt"
    "Tiny pulse" -> "Kort vibration"
    "Double pulse" -> "Dubbel vibration"
    "Long pulse" -> "Lång vibration"
    "Mute for 0.5 s" -> "Tysta i 0,5 s"
    "None" -> "Ingen"
    else -> english
}
