package dev.kalle.bedtime

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

/** Private, bounded-size copies avoid dependence on the picker's temporary URI permission. */
class BackgroundStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("player-backgrounds", Context.MODE_PRIVATE)
    private val directory = File(context.filesDir, "player-backgrounds")
    private val _settings = MutableStateFlow(readSettings())
    val settings = _settings.asStateFlow()

    fun get(id: String): ShowBackgrounds = _settings.value[id] ?: ShowBackgrounds()

    /** Independent files: editing or deleting either series must not affect the other. */
    suspend fun copyFrom(sourceId: String, targetId: String) = withContext(Dispatchers.IO) {
        if (sourceId == targetId) return@withContext
        val created = mutableListOf<File>()
        try {
            synchronized(this@BackgroundStore) {
                fun copy(image: PlayerBackground): PlayerBackground {
                    val source = imageFile(image) ?: return image
                    check(source.isFile) { uiText("The source background is unavailable.", "Bakgrunden du vill kopiera är inte tillgänglig.") }
                    val target = File(directory, "${UUID.randomUUID()}.png")
                    created += target
                    source.copyTo(target)
                    return image.copy(image = target.name)
                }
                val source = get(sourceId)
                val copied = source.copy(player = copy(source.player), list = copy(source.list))
                val previous = get(targetId)
                update(targetId, copied)
                imageFile(previous.player)?.delete()
                imageFile(previous.list)?.delete()
            }
        } catch (error: Exception) {
            created.forEach { it.delete() }
            throw error
        }
    }

    @Synchronized
    fun update(id: String, value: ShowBackgrounds) {
        fun safe(image: PlayerBackground) = image.copy(
            opacity = if (image.opacity.isFinite()) image.opacity.coerceIn(0f, 1f) else 0.20f)
        val safe = value.copy(player = safe(value.player), list = safe(value.list))
        prefs.edit().putString(id, JSONObject().apply {
            put("player", imageJson(safe.player))
            put("list", imageJson(safe.list))
            put("sameAsPlayer", safe.sameAsPlayer)
        }.toString()).apply()
        _settings.value = _settings.value + (id to safe)
    }

    suspend fun importImage(id: String, uri: Uri, view: BackgroundView = BackgroundView.PLAYER) = withContext(Dispatchers.IO) {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val scale = minOf(1.0, 2048.0 / maxOf(info.size.width, info.size.height))
            decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1),
                (info.size.height * scale).roundToInt().coerceAtLeast(1))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB))
        }
        val target = File(directory, "${UUID.randomUUID()}.png")
        try {
            check(directory.isDirectory || directory.mkdirs()) { uiText("Could not store the image.", "Det gick inte att spara bilden.") }
            target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            coroutineContext.ensureActive()
            replaceImage(id, target.name, view)
        } catch (error: Exception) {
            target.delete()
            throw error
        } finally {
            bitmap.recycle()
        }
    }

    @Synchronized
    private fun replaceImage(id: String, filename: String, view: BackgroundView) {
        val settings = get(id)
        val current = settings.stored(view)
        val previous = imageFile(current)
        update(id, settings.withImage(view,
            current.copy(image = filename, enabled = if (current.image == null) true else current.enabled)))
        previous?.delete()
    }

    @Synchronized
    fun removeImage(id: String, view: BackgroundView = BackgroundView.PLAYER) {
        val settings = get(id)
        val current = settings.stored(view)
        val previous = imageFile(current)
        update(id, settings.withImage(view, current.copy(image = null, enabled = false)))
        previous?.delete()
    }

    @Synchronized
    fun removeShow(id: String) {
        imageFile(get(id).player)?.delete()
        imageFile(get(id).list)?.delete()
        prefs.edit().remove(id).apply()
        _settings.value = _settings.value - id
    }

    fun imageFile(settings: PlayerBackground): File? = settings.image
        ?.takeIf { it.matches(Regex("[a-fA-F0-9-]+\\.png")) }?.let { File(directory, it) }

    private fun imageJson(image: PlayerBackground) = JSONObject().apply {
        put("image", image.image ?: JSONObject.NULL)
        put("enabled", image.enabled)
        put("opacity", image.opacity.toDouble())
        put("singleColor", image.singleColor)
        put("color", image.color)
    }

    private fun readImage(json: JSONObject, fallback: PlayerBackground = PlayerBackground()) = PlayerBackground(
        image = if (json.isNull("image")) null else json.getString("image"),
        enabled = json.optBoolean("enabled", fallback.enabled),
        opacity = json.optDouble("opacity", fallback.opacity.toDouble()).toFloat()
            .let { if (it.isFinite()) it.coerceIn(0f, 1f) else fallback.opacity },
        singleColor = json.optBoolean("singleColor"),
        color = json.optInt("color", 0xFFE7C755.toInt()),
    )

    private fun readSettings(): Map<String, ShowBackgrounds> = prefs.all.mapNotNull { (id, raw) ->
        runCatching {
            val json = JSONObject(raw as String)
            id to if (json.has("player")) ShowBackgrounds(
                player = readImage(json.getJSONObject("player")),
                list = readImage(json.optJSONObject("list") ?: JSONObject(), ShowBackgrounds().list),
                sameAsPlayer = json.optBoolean("sameAsPlayer", true),
            ) else {
                // Preserve artwork from the original player-only settings.
                val old = readImage(json)
                ShowBackgrounds(player = old, list = ShowBackgrounds().list.copy(enabled = old.enabled))
            }
        }.getOrNull()
    }.toMap()
}
