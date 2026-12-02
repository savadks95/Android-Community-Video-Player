package app.tgplayer.local

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import app.tgplayer.data.Settings
import org.json.JSONArray
import org.json.JSONObject

/**
 * Files the user picked from Google Drive (or any cloud/document provider) through the system picker
 * (Storage Access Framework). We keep only the `content://` URI and a display name; the OS holds the real
 * access grant, taken as persistable so it survives a reboot. No Google account, OAuth token or API key is
 * involved — the official Drive app serves the file as a `content://` stream that [RoutingDataSource] already
 * plays via Media3's `DefaultDataSource`.
 *
 * tails: a flat list, no folders. Per-file access is all SAF grants without a restricted OAuth scope; in-app
 * folder browsing would need `drive.readonly` + Google verification/CASA (the paid path we chose against).
 */
object CloudFiles {
    data class Entry(val uri: String, val name: String)

    // Parsed once per stored value, like NetworkDrives.all() (OPT-3): re-parses only when the saved list changed.
    @Volatile private var cached: List<Entry>? = null
    @Volatile private var cachedJson: String? = null

    fun all(): List<Entry> {
        val json = Settings.driveFilesJson
        cached?.let { if (json == cachedJson) return it }
        val array = runCatching { JSONArray(json) }.getOrDefault(JSONArray())
        val list = (0 until array.length()).map { i ->
            array.getJSONObject(i).run { Entry(getString("uri"), optString("name")) }
        }
        cached = list
        cachedJson = json
        return list
    }

    /** Persists read access to each newly picked file and appends the ones not already saved. Returns the full list. */
    fun add(context: Context, uris: List<Uri>): List<Entry> {
        val existing = all()
        val have = existing.mapTo(HashSet()) { it.uri }
        val added = uris.mapNotNull { uri ->
            // tails: best-effort — if the grant isn't persistable it still plays this session, just not after a
            // reboot. Upgrade path: drop/flag entries whose permission couldn't be taken.
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            uri.toString().takeIf { it !in have }?.let { Entry(it, displayName(context, uri)) }
        }
        if (added.isEmpty()) return existing
        return (existing + added).also(::save)
    }

    /** Forgets a file here and releases its OS access grant. Returns the remaining list. */
    fun remove(context: Context, uri: String): List<Entry> {
        runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        return all().filter { it.uri != uri }.also(::save)
    }

    private fun save(list: List<Entry>) {
        Settings.driveFilesJson = JSONArray(list.map { JSONObject().put("uri", it.uri).put("name", it.name) }).toString()
    }

    private fun displayName(context: Context, uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "File"
}
