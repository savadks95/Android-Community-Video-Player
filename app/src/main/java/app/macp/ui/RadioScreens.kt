package app.macp.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.session.MediaController
import app.macp.data.RadioBrowser
import app.macp.data.RadioBrowser.Station
import app.macp.player.PlayerActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Internet radio (a code-unlocked extra, see Unlocks): starred stations, then the most played ones in the phone's
 * country, or a name search. Stations play in the normal player as live streams ([PlayerActivity.intent] `live`).
 */
@Composable
internal fun RadioPage(controller: MediaController?, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // tails: the phone's region setting stands in for where the listener is; good enough for "popular near you".
    val country = remember { Locale.getDefault().country }
    var query by rememberSaveable { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    var stations by remember { mutableStateOf<List<Station>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var favourites by remember { mutableStateOf(RadioBrowser.favourites()) }
    // The one term both the search key and the request use: trimmed and lower-cased, so case and stray edge
    // whitespace never change what's searched (the directory returns nothing when a space reaches it).
    val term = query.trim().lowercase()

    // Keyed on the raw field, not `term`, so every edit re-runs it — including a backspace that only removes
    // trailing whitespace, which leaves `term` unchanged but must still refresh a stale result.
    LaunchedEffect(query, retry) {
        if (term.isNotEmpty()) delay(400) // wait for typing to pause before asking the directory
        stations = null
        failed = false
        runCatching { if (term.isEmpty()) RadioBrowser.popular(country) else RadioBrowser.find(term) }
            .onSuccess { stations = it }
            .onFailure { failed = true }
    }

    fun play(s: Station) {
        context.startActivity(PlayerActivity.intent(context, listOf(s.url), listOf(s.name), 0, live = true))
        scope.launch { RadioBrowser.played(s) }
    }
    fun toggleFavourite(s: Station) {
        favourites = if (favourites.any { it.uuid == s.uuid }) favourites.filter { it.uuid != s.uuid } else listOf(s) + favourites
        RadioBrowser.setFavourites(favourites)
    }
    val starred = favourites.map { it.uuid }.toSet()

    @Composable
    fun StationRow(s: Station) {
        val on = s.uuid in starred
        ListRow(
            s.name,
            listOf(s.tags, s.codec + if (s.bitrate > 0) " ${s.bitrate} kbps" else "").filter { it.isNotBlank() }.joinToString(" · "),
            onClick = { play(s) },
            trailing = {
                IconButton(onClick = { toggleFavourite(s) }) {
                    Icon(if (on) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (on) "Remove from favourites" else "Add to favourites", tint = if (on) Cinema.AccentText else Cinema.TextDim)
                }
            },
            leading = {
                WebImage(s.favicon, Modifier.size(48.dp).clip(RoundedCornerShape(13.dp))) { IconTile(Icons.Rounded.Radio, paletteFor(s.name)) }
            },
        )
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 120.dp)) {
        item { BackHeader("Radio", "Live stations from around the world", onBack) }
        item { MiniPlayer(controller, Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) }
        item { SearchField(query, { query = it.take(80) }, "Station name or language", Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) }
        if (term.isEmpty() && favourites.isNotEmpty()) {
            item { Group("Favourites") }
            items(favourites, key = { "fav:${it.uuid}" }) { StationRow(it) }
        }
        item { Group(if (term.isNotEmpty()) "Results" else if (country.isNotEmpty()) "Popular in ${Locale("", country).displayCountry}" else "Popular") }
        val list = stations
        when {
            failed -> item {
                EmptyState("Can't reach the radio directory", "Check your connection, then tap here to try again.", Modifier.pressRing({ retry++ }))
            }
            list == null -> item { LoadingRow() }
            list.isEmpty() -> item { EmptyState("No stations", if (term.isEmpty()) "Search for a station by name." else "Nothing matches “${query.trim()}”.") }
            else -> items(list, key = { it.uuid }) { StationRow(it) }
        }
        // Radio Browser asks for nothing in return, but listeners and rights holders should know where streams come from.
        item {
            Text(
                "Station list from Radio Browser (radio-browser.info), a free community directory. MACP doesn't host these streams; they play straight from each station.",
                Modifier.padding(horizontal = 8.dp, vertical = 16.dp), style = MaterialTheme.typography.bodySmall, color = Cinema.TextDim,
            )
        }
    }
}
