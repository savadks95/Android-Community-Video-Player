package app.macp.local

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import app.macp.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

    /** One SAF root the user can open: a cloud account (Drive, OneDrive, Dropbox, TeraBox…). [initialUri] jumps
     *  the system picker straight into it; [key] is a stable list key. */
    data class CloudApp(val key: String, val title: String, val summary: String?, val initialUri: Uri)

    /** The device's own on-device document providers — shown under Browse's "Storage", not as cloud apps. */
    private val LOCAL_AUTHORITIES = setOf(
        "com.android.externalstorage.documents",
        "com.android.providers.downloads.documents",
        "com.android.providers.media.documents",
        "com.android.mtp.documents",
    )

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

    /** Cloud/network document providers installed on the device, as SAF roots, each with a "jump into it" URI.
     *  Found via the standard DOCUMENTS_PROVIDER query (needs the manifest `<queries>` entry on Android 11+);
     *  the device's own local providers are dropped so only actual cloud apps remain.
     *
     * tails: "cloud" is a heuristic — SAF only exposes FLAG_LOCAL_ONLY, honoured unevenly, so we also drop the
     * four AOSP local authorities. A strictly-local third-party provider could still slip in. Upgrade path:
     * maintain an allowlist of known cloud authorities. */
    suspend fun providers(context: Context): List<CloudApp> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val resolved = runCatching {
            pm.queryIntentContentProviders(Intent(DocumentsContract.PROVIDER_INTERFACE), 0)
        }.getOrDefault(emptyList())
        val out = ArrayList<CloudApp>()
        for (ri in resolved) {
            val authority = ri.providerInfo?.authority ?: continue
            if (authority in LOCAL_AUTHORITIES) continue
            // tails: provider may refuse the query (permission/sign-in) — skip it rather than fail the whole list.
            runCatching {
                context.contentResolver.query(DocumentsContract.buildRootsUri(authority), null, null, null, null)?.use { c ->
                    val fi = c.getColumnIndex(DocumentsContract.Root.COLUMN_FLAGS)
                    val ti = c.getColumnIndex(DocumentsContract.Root.COLUMN_TITLE)
                    val si = c.getColumnIndex(DocumentsContract.Root.COLUMN_SUMMARY)
                    val rdi = c.getColumnIndex(DocumentsContract.Root.COLUMN_ROOT_ID)
                    val di = c.getColumnIndex(DocumentsContract.Root.COLUMN_DOCUMENT_ID)
                    while (c.moveToNext()) {
                        val flags = if (fi >= 0) c.getInt(fi) else 0
                        if (flags and DocumentsContract.Root.FLAG_LOCAL_ONLY != 0) continue
                        val rootId = rdi.takeIf { it >= 0 }?.let { c.getString(it) } ?: continue
                        val title = ti.takeIf { it >= 0 }?.let { c.getString(it) }?.takeIf { it.isNotBlank() } ?: continue
                        val summary = si.takeIf { it >= 0 }?.let { c.getString(it) }?.takeIf { it.isNotBlank() }
                        val docId = di.takeIf { it >= 0 }?.let { c.getString(it) }
                        val initial = if (docId != null) DocumentsContract.buildDocumentUri(authority, docId)
                        else DocumentsContract.buildRootUri(authority, rootId)
                        out.add(CloudApp("$authority/$rootId", title, summary, initial))
                    }
                }
            }
        }
        out.sortedBy { it.title.lowercase() }
    }

    /** A system file-picker intent filtered to video/audio; [initialUri] opens it inside a specific provider root. */
    fun pickIntent(initialUri: Uri? = null): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "*/*"
        putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("video/*", "audio/*"))
        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        if (initialUri != null) putExtra(DocumentsContract.EXTRA_INITIAL_URI, initialUri)
    }

    /** URIs from an ACTION_OPEN_DOCUMENT result — [Intent.getClipData] for multi-select, else [Intent.getData]. */
    fun urisFrom(data: Intent?): List<Uri> {
        val clip = data?.clipData
        return when {
            clip != null -> (0 until clip.itemCount).map { clip.getItemAt(it).uri }
            else -> data?.data?.let { listOf(it) } ?: emptyList()
        }
    }

    private fun displayName(context: Context, uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "File"
}
