package app.tgplayer.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.tgplayer.data.Settings
import app.tgplayer.local.CloudFiles
import app.tgplayer.player.PlayerActivity

/**
 * Files added from Google Drive and other cloud apps through the system picker (Storage Access Framework).
 * A flat list: tap to play (the rest of the list queues), long-press to remove. "Add" opens the OS picker
 * filtered to video/audio — the user browses their Drive there. No in-app sign-in: the official Drive app
 * serves each file as a `content://` stream, so nothing here touches a Google account, token or API key.
 */
@Composable
fun DriveScreen(onExit: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var files by remember { mutableStateOf(CloudFiles.all()) }
    var pendingPlay by remember { mutableStateOf<Int?>(null) } // index awaiting the "downloads first" OK
    val play: (Int) -> Unit = { idx -> context.startActivity(PlayerActivity.intent(context, files.map { it.uri }, files.map { it.name }, idx)) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) files = CloudFiles.add(context, uris)
    }
    BackHandler(onBack = onExit)
    LazyColumn(modifier, contentPadding = bottomPad) {
        item { BackHeader("Google Drive", "Videos and music you add from Drive or other cloud apps", onExit) }
        item {
            ListRow("Add from Google Drive", "Pick files from Drive, OneDrive, Dropbox…", { pick.launch(arrayOf("video/*", "audio/*")) }) {
                IconTile(Icons.Rounded.Add, Cinema.Accent, tint = Cinema.OnAccent)
            }
        }
        if (files.isEmpty()) {
            item {
                EmptyState(
                    "Nothing added yet",
                    "Tap “Add from Google Drive” to pick videos or music. You browse your Drive in the system picker, and what you pick stays here for next time.",
                )
            }
        } else {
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
            "Google Drive doesn't stream — the file has to download fully before it starts playing, so a large file can take a while (and may use mobile data). Play it anyway?",
            "OK",
            onConfirm = { dont -> if (dont) Settings.driveDownloadNoticeAck = true; pendingPlay = null; play(i) },
            onCancel = { pendingPlay = null },
        )
    }
}
