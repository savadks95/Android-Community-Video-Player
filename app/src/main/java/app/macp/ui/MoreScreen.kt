package app.macp.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.macp.BuildConfig
import app.macp.R
import app.macp.data.Library
import app.macp.data.Settings
import app.macp.data.Storage
import app.macp.data.Store
import app.macp.data.Unlock
import app.macp.data.Unlocks
import app.macp.player.StreamCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.reflect.KMutableProperty0

/** Settings: playback, network buffering, storage, files, about. */
@Composable
fun MoreScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var limit by remember { mutableIntStateOf(Settings.cacheLimitGb) }
    var refresh by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    val networkCache by produceState(0L, refresh) { value = withContext(Dispatchers.IO) { runCatching { StreamCache.usedBytes(context) }.getOrDefault(0L) } }
    var showLicences by rememberSaveable { mutableStateOf(false) }
    if (showLicences) {
        BackHandler { showLicences = false }
        LicencesScreen(onBack = { showLicences = false }, modifier)
        return
    }
    var showHidden by rememberSaveable { mutableStateOf(false) }
    if (showHidden) {
        BackHandler { showHidden = false }
        HiddenFoldersScreen(onBack = { showHidden = false }, modifier)
        return
    }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    if (showHistory) {
        BackHandler { showHistory = false }
        ContinueWatchingScreen(onBack = { showHistory = false }, modifier)
        return
    }
    var showRedeem by rememberSaveable { mutableStateOf(false) }
    val unlocked by Unlocks.unlocked.collectAsState()

    LazyColumn(modifier, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp)) {
        item { BrandHeader("More", "Settings and storage") }

        item { Group("Privacy") }
        item { Toggle("Incognito", "Don't save watch history or resume positions while this is on", Settings::incognito) }

        item { Group("Appearance") }
        item {
            Column(Modifier.padding(vertical = 8.dp)) {
                Text("Theme", style = MaterialTheme.typography.titleSmall)
                Text("Cinema is velvet and amber; Box office is ink black and coral; Haze is frosted glass tinted by the song playing; Eclipse is true black for OLED screens.", style = MaterialTheme.typography.bodySmall, color = Cinema.TextDim)
                Spacer(Modifier.height(10.dp))
                var theme by remember { mutableStateOf(Cinema.theme) }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    PillTabs(AppTheme.entries, theme, { it.label }, {
                        theme = it
                        Cinema.switch(it)
                        Settings.theme = it.ordinal
                    })
                }
            }
        }

        item { Group("Playback") }
        item { Toggle("Resume where you left off", "Local files and links start from the last position", Settings::resume) }
        item { Toggle("Play next file automatically", "When a file ends, play the next one in the folder. Applies the next time the player starts.", Settings::autoPlayNext) }
        item { Toggle("Background play for videos", "Keep the sound going after leaving the player", Settings::backgroundVideo) }
        item { Toggle("Picture-in-picture on leave", "Pressing Home while a video plays shrinks it to a small window", Settings::autoPip) }
        item { Toggle("Prefer FFmpeg audio decoder", "Use FFmpeg before the phone's own decoders. Turn on if some files have no sound. Applies the next time the player starts.", Settings::preferFfmpeg) }

        item { Group("Network streams") }
        item { Toggle("Download ahead to disk", "Links keep buffering to storage while paused, instead of a small memory buffer", Settings::readAhead) }

        item { Group("Storage") }
        item {
            Column(Modifier.padding(vertical = 8.dp)) {
                Text("Streaming cache limit", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Shared by Telegram and network links. Older streamed files are removed first; offline downloads never are.",
                    style = MaterialTheme.typography.bodySmall, color = Cinema.TextDim,
                )
                Spacer(Modifier.height(10.dp))
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    PillTabs(Storage.limitChoicesGb, limit, { "$it GB" }, {
                        limit = it
                        Settings.cacheLimitGb = it
                        message = "Network cache limit applies after the app restarts"
                    })
                }
            }
        }
        item {
            ActionRow("Clear network cache", "Using ${formatSize(networkCache).ifEmpty { "nothing" }}") {
                scope.launch {
                    withContext(Dispatchers.IO) { runCatching { StreamCache.clear(context) } }
                    refresh++
                    message = "Network cache cleared"
                }
            }
        }
        item {
            ActionRow("Clear watch history", "Forget positions for local files and links") {
                scope.launch { Store.clearHistory(); message = "History cleared" }
            }
        }
        item {
            ActionRow("Clear Continue watching", "Pick videos to remove from Continue watching") { showHistory = true }
        }

        item { Group("Files") }
        item { Toggle("Show hidden files", "Include folders and files whose names start with a dot", Settings::showHiddenFiles) }
        item {
            ActionRow("Hidden folders", "Folders and files you hid from Browse and the Videos & Music lists") {
                showHidden = true
            }
        }

        message?.let { item { Text(it, Modifier.padding(vertical = 10.dp), color = Cinema.AccentText, style = MaterialTheme.typography.bodySmall) } }

        item { Group("About") }
        item {
            Text(
                "MACP ${BuildConfig.VERSION_NAME}\nTDLib 1.8.70 · Media3 1.11.1 · FFmpeg 6.0.1 audio decoders · dav1d 1.5.5 AV1 decoder\nAll built from official sources.\n\n" +
                    "An unofficial app built on the Telegram API; not made or endorsed by Telegram.\n\n" +
                    // Store reviewers and rights holders look for this: the app is a player, not a content source.
                    "MACP doesn't host or provide any videos or music. It plays files on this phone, in your own " +
                    "Telegram chats and on servers you connect to. Only play content you have the rights to.",
                Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = Cinema.TextDim,
            )
        }
        // TMDB's API terms require this notice and a link back for the Library's posters and details.
        item {
            ActionRow("Movie and TV data from TMDB", "This product uses the TMDB API but is not endorsed or certified by TMDB.") {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.themoviedb.org"))) }
            }
        }
        // Google Play requires a privacy policy link inside the app as well as on the store listing.
        item {
            ActionRow("Privacy policy", "What MACP keeps on this phone and what it sends where") {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_POLICY_URL))) }
            }
        }
        // Apache 2.0, MIT, BSD, LGPL (FFmpeg) and OFL (Montserrat) all require their notices to ship with the app.
        item {
            ActionRow("Open-source licences", "FFmpeg, dav1d, TDLib, AndroidX and the other software MACP is built on") {
                showLicences = true
            }
        }

        // Extras redeemed with a code, each with its own switch; the Redeem code row stays last.
        if (unlocked.isNotEmpty()) item { Group("Unlocked") }
        items(Unlock.entries.filter { it in unlocked }, key = { it.name }) { u ->
            when (u) {
                Unlock.SEASONS -> Toggle(u.title, u.note, Unlocks::seasonsOn)
                Unlock.RADIO -> Toggle(u.title, u.note, Unlocks::radioOn)
            }
        }
        item { ActionRow("Redeem code", "Got a code? Enter it to unlock an extra") { showRedeem = true } }
    }
    if (showRedeem) RedeemDialog(onDismiss = { showRedeem = false })
}

/** Takes a code (trimmed, any case); a match is saved encrypted and switched on ([Unlocks]). */
@Composable
private fun RedeemDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var code by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    fun submit() {
        if (checking || code.isBlank()) return
        checking = true
        scope.launch {
            val u = Unlocks.match(code)
            if (u == null) {
                checking = false
                error = "That code isn't valid"
                return@launch
            }
            val saved = runCatching { Unlocks.redeem(u) }
            checking = false
            saved.onSuccess { fresh ->
                Toast.makeText(context, if (fresh) "${u.title} unlocked" else "${u.title} is already unlocked", Toast.LENGTH_SHORT).show()
                onDismiss()
            }.onFailure { error = "Couldn't save it on this phone. Try again." }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Redeem code") },
        text = {
            OutlinedTextField(
                code, { code = it.take(64); error = null },
                singleLine = true,
                placeholder = { Text("Code") },
                isError = error != null,
                supportingText = error?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Cinema.AccentText, unfocusedBorderColor = Cinema.Line, cursorColor = Cinema.AccentText),
            )
        },
        confirmButton = { TextButton(enabled = !checking && code.isNotBlank(), onClick = ::submit) { Text("Redeem") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = Cinema.Dialog,
    )
}

/** The bundled third-party notices, one Text per paragraph so the ~300 KB file scrolls lazily. */
@Composable
private fun LicencesScreen(onBack: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val paragraphs by produceState(emptyList<String>()) {
        value = withContext(Dispatchers.IO) {
            // git's autocrlf may check the file out with \r\n on Windows, so normalise before splitting.
            context.resources.openRawResource(R.raw.third_party_notices).bufferedReader().use { it.readText() }
                .replace("\r\n", "\n").split("\n\n")
        }
    }
    LazyColumn(modifier, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp)) {
        item { BackHeader("Open-source licences", "Software MACP is built on", onBack) }
        items(paragraphs) { p ->
            // Section headings are "====…\n== Title" paragraphs in the notices file.
            if (p.startsWith("====") && "\n== " in p) Group(p.substringAfter("\n== "))
            else Text(p, Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = Cinema.TextDim)
        }
    }
}

/** Manage the folders and files hidden from Browse and the media lists: each can be shown again. */
@Composable
private fun HiddenFoldersScreen(onBack: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    var hidden by remember { mutableStateOf(Settings.excludedFolders) }
    LazyColumn(modifier, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp)) {
        item { BackHeader("Hidden folders", "Hidden from Browse and the Videos & Music lists", onBack) }
        if (hidden.isEmpty()) item { EmptyState("Nothing hidden", "Long-press items in Browse and tap Hide to keep them out of the lists.") }
        items(hidden, key = { it }) { entry ->
            ListRow(
                entry.trimEnd('/').substringAfterLast('/').ifEmpty { entry },
                entry,
                onClick = {},
                trailing = {
                    TextButton(onClick = {
                        Settings.excludedFolders = Settings.excludedFolders.filterNot { it == entry }
                        hidden = Settings.excludedFolders
                        AppEvents.resumed.value++ // re-scan the Videos/Music grids
                        Toast.makeText(context, "Shown again", Toast.LENGTH_SHORT).show()
                    }) { Text("Unhide") }
                },
            ) { IconTile(Icons.Rounded.VisibilityOff, Cinema.AccentWarm, 44.dp) }
        }
    }
}

private data class ContinueItem(val key: String, val title: String, val fraction: Float, val delete: suspend () -> Unit)

/** Continue-watching entries: Telegram positions (resolved to titles) plus local/link history still under 95%. */
private suspend fun loadContinueItems(): List<ContinueItem> = withContext(Dispatchers.IO) {
    val tg = Store.continueWatching().map { p ->
        val title = runCatching { Library.message(p.ref.chatId, p.ref.messageId)?.title }.getOrNull()
        ContinueItem("tg:${p.ref.chatId}/${p.ref.messageId}", title?.ifBlank { null } ?: "Telegram video", p.fraction) { Store.removeProgress(p.ref) }
    }
    val local = Store.recentHistory(500).filter { !it.watched }.map { h ->
        ContinueItem("h:${h.uri}", h.title, h.fraction) { Store.removeHistory(h.uri) }
    }
    tg + local
}

/** Clear history: the Continue-watching list with per-item multi-select delete. */
@Composable
private fun ContinueWatchingScreen(onBack: () -> Unit, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<ContinueItem>?>(null) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload) { items = loadContinueItems() }
    LazyColumn(modifier, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp)) {
        item {
            BackHeader("Clear history", "Remove items from Continue watching", onBack) {
                if (selected.isNotEmpty()) TextButton(onClick = {
                    val gone = items.orEmpty().filter { it.key in selected }
                    scope.launch { gone.forEach { it.delete() }; selected = emptySet(); reload++ }
                }) { Text("Delete ${selected.size}", color = Cinema.Danger) }
            }
        }
        val list = items
        when {
            list == null -> item { LoadingRow() }
            list.isEmpty() -> item { EmptyState("Nothing to clear", "Videos you're part-way through show up here.") }
            else -> items(list, key = { it.key }) { ci ->
                val checked = ci.key in selected
                Row(
                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                        .clickable { selected = if (checked) selected - ci.key else selected + ci.key }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked, { on -> selected = if (on) selected + ci.key else selected - ci.key })
                    Column(Modifier.weight(1f).padding(start = 4.dp)) {
                        Text(ci.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${(ci.fraction * 100).roundToInt()}% watched", style = MaterialTheme.typography.bodySmall, color = Cinema.TextDim)
                    }
                }
            }
        }
    }
}

const val PRIVACY_POLICY_URL = "https://github.com/savadks95/Android-Community-Video-Player/blob/main/docs/privacy-policy.md"

@Composable
internal fun Group(title: String) =
    SectionTitle(title, Modifier.padding(top = 26.dp, bottom = 6.dp))

@Composable
private fun Toggle(title: String, note: String, setting: KMutableProperty0<Boolean>) {
    var on by remember { mutableStateOf(setting.get()) }
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable { on = !on; setting.set(on) }.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(note, style = MaterialTheme.typography.bodySmall, color = Cinema.TextDim)
        }
        Switch(on, { on = it; setting.set(it) }, colors = SwitchDefaults.colors(checkedTrackColor = Cinema.AccentFill))
    }
}

@Composable
private fun ActionRow(title: String, note: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onClick).padding(vertical = 12.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = Cinema.Danger)
        Text(note, style = MaterialTheme.typography.bodySmall, color = Cinema.TextDim)
    }
}
