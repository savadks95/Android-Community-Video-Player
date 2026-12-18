package app.macp.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ConnectedTv
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.macp.ui.Cinema
import app.macp.ui.IconTile
import app.macp.ui.ListRow
import app.macp.ui.PrimaryButton

/** Top-bar button beside the Chromecast one: DLNA TVs. Lit while one plays; opens the TV picker. */
@Composable
fun DlnaButton() {
    val device by PlaybackService.dlnaDevice.collectAsState()
    var open by remember { mutableStateOf(false) }
    val on = device
    IconButton(onClick = { open = true }) {
        Icon(
            if (on != null) Icons.Rounded.ConnectedTv else Icons.Rounded.Tv,
            if (on != null) "Playing on ${on.name}" else "Play on a TV (DLNA)",
            tint = if (on != null) Cinema.AccentText else Color.White,
        )
    }
    if (open) DlnaSheet(on, onDismiss = { open = false })
}

/** Finds DLNA TVs on the Wi-Fi; tapping one moves playback there. While one plays, also offers Stop casting. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DlnaSheet(current: DlnaDevice?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var searches by remember { mutableIntStateOf(0) }
    val found by produceState<List<DlnaDevice>?>(null, searches) {
        value = null
        value = Dlna.search(context)
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Cinema.Sheet) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).navigationBarsPadding()) {
            Text("Play on a TV", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Smart TVs and boxes with DLNA (screen sharing, media renderer) on the same Wi-Fi. For Chromecast and Google TV, use the cast button.",
                style = MaterialTheme.typography.bodySmall, color = Cinema.TextDim,
            )
            Spacer(Modifier.height(14.dp))
            if (current != null) {
                Text("Playing on ${current.name}", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                PrimaryButton("Stop casting", icon = Icons.Rounded.Tv) {
                    PlaybackService.playOnDlna(null)
                    onDismiss()
                }
                Spacer(Modifier.height(14.dp))
            }
            val list = found
            when {
                list == null -> Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), color = Cinema.AccentText, strokeWidth = 2.5.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Looking for TVs…", style = MaterialTheme.typography.bodyMedium)
                }
                list.isEmpty() -> Text(
                    "No TVs found. Check the TV is on, on the same Wi-Fi as this phone, and has DLNA or screen sharing turned on.",
                    Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium,
                )
                else -> list.forEach { d ->
                    ListRow(d.name, if (d == current) "Playing now" else null, {
                        if (d != current) PlaybackService.playOnDlna(d)
                        onDismiss()
                    }) { IconTile(Icons.Rounded.Tv, size = 40.dp) }
                }
            }
            TextButton(onClick = { searches++ }, enabled = found != null) { Text("Search again") }
        }
    }
}
