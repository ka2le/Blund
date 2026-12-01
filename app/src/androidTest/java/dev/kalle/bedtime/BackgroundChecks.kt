package dev.kalle.bedtime

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.net.Uri
import kotlinx.coroutines.runBlocking
import java.io.File
import org.json.JSONObject
import kotlin.math.abs

/** Uses Android's real decoder, file storage, preferences, and color filter. */
internal fun runBackgroundChecks(context: Context, results: MutableList<String>) = runBlocking {
    context.getSharedPreferences("player-backgrounds", Context.MODE_PRIVATE).edit()
        .putString("legacy-book", JSONObject().put("image", "0000-1111.png").put("enabled", true)
            .put("opacity", 0.50).put("singleColor", true).put("color", Color.YELLOW).toString()).apply()
    val store = BackgroundStore(context)
    val migrated = store.get("legacy-book")
    check(migrated.player.image == "0000-1111.png" && migrated.player.enabled && migrated.sameAsPlayer)
    check(migrated.forView(BackgroundView.LIST).opacity == 0.40f && migrated.forView(BackgroundView.LIST).color == Color.YELLOW)
    store.update("legacy-book", migrated)
    check(BackgroundStore(context).get("legacy-book") == migrated)
    results += "Existing player artwork migrates to the shared setup without losing colors or opacity"
    val source = File(context.filesDir, "background-source.png")
    val original = Bitmap.createBitmap(3000, 1500, Bitmap.Config.ARGB_8888)
    original.eraseColor(Color.RED)
    source.outputStream().use { check(original.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    original.recycle()
    store.importImage("book-a", Uri.fromFile(source))
    val initial = store.get("book-a").player
    check(initial.enabled && initial.opacity == 0.20f && !initial.singleColor)
    val stored = checkNotNull(store.imageFile(initial))
    val decoded = checkNotNull(BitmapFactory.decodeFile(stored.path))
    check(decoded.width == 2048 && decoded.height == 1024)
    check(Color.red(decoded.getPixel(50, 50)) == 255)
    decoded.recycle()
    source.delete()
    check(stored.exists())
    results += "Background import: bounded 2048x1024 copy survives deleting the source"

    store.update("book-a", store.get("book-a").copy(player = initial.copy(enabled = false, opacity = 0.37f, singleColor = true, color = Color.YELLOW)))
    val restored = BackgroundStore(context)
    check(restored.get("book-a") == store.get("book-a"))
    check(!restored.get("book-a").player.enabled && stored.exists())
    check(restored.get("book-b") == ShowBackgrounds())
    results += "Background persistence: disabled image, opacity and exact color survive reopening; shows stay independent"

    source.writeText("not an image")
    check(runCatching { store.importImage("book-a", Uri.fromFile(source)) }.isFailure)
    check(store.get("book-a").player.image == initial.image && stored.exists())
    results += "Invalid replacement preserves the previous artwork and settings"

    val pixels = Bitmap.createBitmap(3, 1, Bitmap.Config.ARGB_8888)
    pixels.setPixel(0, 0, Color.RED)
    pixels.setPixel(1, 0, Color.GREEN)
    pixels.setPixel(2, 0, Color.BLUE)
    val output = Bitmap.createBitmap(3, 1, Bitmap.Config.ARGB_8888)
    Canvas(output).drawBitmap(pixels, 0f, 0f, Paint().apply {
        colorFilter = ColorMatrixColorFilter(ColorMatrix(backgroundColorMatrix(Color.YELLOW)))
    })
    for (x in 0..2) {
        val color = output.getPixel(x, 0)
        check(Color.red(color) > 0 && abs(Color.red(color) - Color.green(color)) <= 1 && Color.blue(color) == 0)
    }
    pixels.recycle()
    output.recycle()
    results += "Android color filter: red, green and blue all become yellow, preserving their brightness"

    val second = Bitmap.createBitmap(100, 200, Bitmap.Config.ARGB_8888)
    second.eraseColor(Color.BLUE)
    source.outputStream().use { check(second.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    second.recycle()
    store.importImage("book-a", Uri.fromFile(source), BackgroundView.LIST)
    val listImage = checkNotNull(store.imageFile(store.get("book-a").list))
    check(listImage.exists() && listImage != stored && stored.exists())
    store.update("book-a", store.get("book-a").copy(sameAsPlayer = false,
        list = store.get("book-a").list.copy(opacity = 0.43f, singleColor = true, color = Color.CYAN)))
    val separate = store.get("book-a")
    check(BackgroundStore(context).get("book-a") == separate)
    check(separate.forView(BackgroundView.LIST).color == Color.CYAN && separate.forView(BackgroundView.PLAYER).color == Color.YELLOW)
    results += "Two private images and separate appearance settings persist independently"

    store.update("book-a", separate.copy(sameAsPlayer = true))
    check(store.get("book-a").forView(BackgroundView.LIST).image == initial.image)
    check(store.get("book-a").forView(BackgroundView.LIST).enabled && !store.get("book-a").player.enabled)
    check(listImage.exists() && store.get("book-a").list == separate.list)
    store.update("book-a", store.get("book-a").copy(sameAsPlayer = false))
    check(BackgroundStore(context).get("book-a") == separate)
    results += "Sharing preserves the second image and the two independent enable states"

    store.importImage("book-a", Uri.fromFile(source), BackgroundView.LIST)
    check(!listImage.exists() && stored.exists())
    val replacement = checkNotNull(store.imageFile(store.get("book-a").list))
    check(replacement.exists() && replacement != listImage)
    check(store.get("book-a").list.opacity == 0.43f && store.get("book-a").list.color == Color.CYAN)
    results += "Replacing the list image deletes only its old copy and keeps its appearance settings"

    val copiedAppearance = store.get("book-a")
    store.copyFrom("book-a", "book-copy")
    val copied = store.get("book-copy")
    check(copied.copy(player = copied.player.copy(image = copiedAppearance.player.image),
        list = copied.list.copy(image = copiedAppearance.list.image)) == copiedAppearance)
    val copiedPlayer = checkNotNull(store.imageFile(copied.player))
    val copiedList = checkNotNull(store.imageFile(copied.list))
    check(copiedPlayer != stored && copiedList != replacement)
    check(copiedPlayer.readBytes().contentEquals(stored.readBytes()))
    check(copiedList.readBytes().contentEquals(replacement.readBytes()))
    check(BackgroundStore(context).get("book-copy") == copied)
    results += "Copy settings creates independent player/list images and preserves every appearance option"

    store.update("broken-copy", copiedAppearance.copy(list = copiedAppearance.list.copy(image = "deed-beef.png")))
    val fileCount = File(context.filesDir, "player-backgrounds").listFiles()!!.size
    check(runCatching { store.copyFrom("broken-copy", "book-copy") }.isFailure)
    check(store.get("book-copy") == copied && copiedPlayer.exists() && copiedList.exists())
    check(File(context.filesDir, "player-backgrounds").listFiles()!!.size == fileCount)
    results += "Failed copy preserves target artwork/settings and removes partially copied files"

    store.removeImage("book-a")
    check(!stored.exists() && store.get("book-a").player.image == null && !store.get("book-a").player.enabled)
    check(store.get("book-a").player.color == Color.YELLOW && store.get("book-a").player.opacity == 0.37f)
    check(replacement.exists())
    store.removeShow("book-a")
    check(!replacement.exists() && BackgroundStore(context).get("book-a") == ShowBackgrounds())
    check(copiedPlayer.exists() && copiedList.exists())
    store.removeShow("book-copy")
    check(!copiedPlayer.exists() && !copiedList.exists())
    store.copyFrom("book-empty", "legacy-book")
    check(store.get("legacy-book") == ShowBackgrounds())
    source.delete()
    results += "Background removal clears private artwork; removing a show clears its appearance settings"
}
