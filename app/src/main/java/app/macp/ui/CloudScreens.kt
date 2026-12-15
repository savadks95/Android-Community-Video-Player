package app.macp.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.macp.data.Settings
import app.macp.local.CloudFiles
import app.macp.player.PlayerActivity

/**
 * Cloud apps on the device (Drive accounts, OneDrive, Dropbox, TeraBox…), listed as SAF roots: tap one to open
 * the system picker jumped straight into it and pick videos/music. Files you pick are kept below (tap to play,
 * long-press to remove). No in-app sign-in: the cloud app itself serves each file as a `content://` stream, so
 * nothing here touches an account, token or API key.
 */
@Composable
fun DriveScreen(onExit: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<CloudFiles.CloudApp>?>(null) } // null while still enumerating
    var files by remember { mutableStateOf(CloudFiles.all()) }
    var pendingPlay by remember { mutableStateOf<Int?>(null) } // index awaiting the "downloads first" OK
    val play: (Int) -> Unit = { idx -> context.startActivity(PlayerActivity.intent(context, files.map { it.uri }, files.map { it.name }, idx)) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val uris = CloudFiles.urisFrom(res.data)
            if (uris.isNotEmpty()) files = CloudFiles.add(context, uris)
        }
    }
    LaunchedEffect(Unit) { apps = CloudFiles.providers(context) }
    BackHandler(onBack = onExit)
    LazyColumn(modifier, contentPadding = bottomPad) {
        item { BackHeader("Cloud Drive", "Open a cloud app and pick videos or music", onExit) }
        apps?.let { list ->
            items(list, key = { it.key }) { app ->
                ListRow(app.title, app.summary ?: "Cloud storage", { pick.launch(CloudFiles.pickIntent(app.initialUri)) }) {
                    IconTile(Icons.Rounded.Cloud, paletteFor(app.summary ?: app.title))
                }
            }
            item {
                ListRow(
                    if (list.isEmpty()) "Open the file picker" else "Other apps…",
                    "Browse every cloud and file app in Android's picker",
                    { pick.launch(CloudFiles.pickIntent()) },
                ) { IconTile(Icons.Rounded.Add, Cinema.Accent, tint = Cinema.OnAccent) }
            }
            if (list.isEmpty() && files.isEmpty()) {
                item {
                    EmptyState(
                        "No cloud apps found",
                        "Install Google Drive, OneDrive, Dropbox or another cloud app and it shows up here. You can still open Android's own file picker above.",
                    )
                }
            }
        }
        if (files.isNotEmpty()) {
            item { SectionTitle("Added files", Modifier.padding(start = 8.dp, top = 16.dp, bottom = 4.dp)) }
            itemsIndexed(files, key = { _, f -> f.uri }) { i, f ->
                ListRow(
                    f.name, "Cloud file",
                    { if (Settings.driveDownloadNoticeAck) play(i) else pendingPlay = i },
                    onLongClick = { files = CloudFiles.remove(context, f.uri) },
                ) { IconTile(Icons.Rounded.Cloud, paletteFor(f.name)) }
            }
        }
    }
    pendingPlay?.let { i ->
        DismissibleNotice(
            "Downloads before it plays",
            "Cloud files don't stream — the file has to download fully before it starts playing, so a large file can take a while (and may use mobile data). Play it anyway?",
            "OK",
            onConfirm = { dont -> if (dont) Settings.driveDownloadNoticeAck = true; pendingPlay = null; play(i) },
            onCancel = { pendingPlay = null },
        )
    }
}
