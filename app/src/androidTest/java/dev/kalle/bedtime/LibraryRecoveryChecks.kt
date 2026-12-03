package dev.kalle.bedtime

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Real AtomicFile/preferences/private artwork checks in the runner's isolated context. */
internal fun runLibraryRecoveryChecks(context: Context, results: MutableList<String>) = runBlocking {
    val index = File(context.filesDir, "library.json")
    val corrupt = "[{recoverable name and order, unfinished JSON".toByteArray()
    index.writeBytes(corrupt)
    val library = Library(context)
    check(library.loadError != null)
    check(runCatching { library.addTree(Uri.parse("content://fixture/tree/root")) }.isFailure)
    check(runCatching { library.rename("anything", "Replacement") }.isFailure)
    check(index.readBytes().contentEquals(corrupt))
    library.retryLoad()
    check(library.loadError != null && index.readBytes().contentEquals(corrupt))
    val backup = library.rebuild()
    check(backup.readBytes().contentEquals(corrupt))
    check(library.loadError == null && JSONArray(index.readText()).length() == 0)
    check(Library(context).loadError == null)
    results += "Library recovery: unreadable index blocks writes; failed Retry preserves bytes; explicit rebuild keeps an exact backup"

    fun encoded(id: String) = JSONObject().put("id", id).put("name", "Named $id")
        .put("manualOrder", true).put("tracks", JSONArray().put(JSONObject().put("uri", "file:///$id.mp3")
            .put("filename", "$id.mp3").put("folders", JSONArray())))
    val valid = JSONArray().put(encoded("before")).put(encoded("removed")).put(encoded("after")).toString()
    index.writeText("unreadable again")
    val retry = Library(context)
    index.writeText(valid)
    retry.retryLoad()
    check(retry.loadError == null && retry.shows.value.map { it.id } == listOf("before", "removed", "after"))
    results += "Library recovery: Retry loads a repaired original index without rebuilding"

    val show = retry.shows.value[1]
    val position = Progress(show.tracks.single().uri, 123_456)
    retry.saveProgress(show.id, position)
    retry.lastShowId = show.id
    val artworkDir = File(context.filesDir, "player-backgrounds").apply { mkdirs() }
    val playerImage = File(artworkDir, "ab12-cd34.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
    val listImage = File(artworkDir, "ef56-ab78.png").apply { writeBytes(byteArrayOf(4, 5, 6)) }
    val appearance = ShowBackgrounds(player = PlayerBackground(image = playerImage.name, enabled = true),
        list = PlayerBackground(image = listImage.name, enabled = true), sameAsPlayer = false)
    retry.backgrounds.update(show.id, appearance)
    val removed = retry.remove(show.id)
    check(playerImage.exists() && listImage.exists() && retry.lastShowId == null)
    retry.undoRemoval(removed)
    check(retry.shows.value[1] == show && retry.progress(show.id) == position && retry.lastShowId == show.id)
    check(retry.backgrounds.get(show.id) == appearance && playerImage.exists() && listImage.exists())
    check(Library(context).shows.value == retry.shows.value)
    check(BackgroundStore(context).get(show.id) == appearance)
    retry.finishRemoval(removed) // A stale dismissal cannot delete restored artwork.
    check(playerImage.exists() && listImage.exists())
    results += "Removal Undo: exact identity, name, manual track order, library slot, progress and both artwork files survive and persist"
    val dismissed = retry.remove(show.id)
    retry.finishRemoval(dismissed)
    check(!playerImage.exists() && !listImage.exists())
    results += "Removal dismissal: private artwork is cleaned only after the recovery window closes"
}
