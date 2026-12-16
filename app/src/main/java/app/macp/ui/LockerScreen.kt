package app.macp.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.macp.data.Settings
import app.macp.local.LocalItem
import app.macp.local.LocalMedia
import app.macp.local.Locker
import app.macp.local.mediaDeleteRequest
import app.macp.player.PlayerActivity
import kotlinx.coroutines.launch
import java.io.File

/**
 * Unlocked for this visit to the Locker. In memory only, so no saved state can bypass the screen lock; cleared when
 * the Locker is left and when the app goes to the background, except while one of its videos plays ([playing]).
 */
private object LockerGate {
    @Volatile var open = false
    @Volatile var playing = false
}

private fun Context.hasScreenLock() = getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

/** Asks for the phone's own screen lock (fingerprint, face, PIN, pattern or password); [onResult] gets whether it passed. */
@RequiresApi(30)
private fun Context.askScreenLock(onResult: (Boolean) -> Unit) {
    BiometricPrompt.Builder(this)
        .setTitle("Open the Locker")
        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        .build()
        .authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onResult(true)
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onResult(false)
        })
}

/**
 * The Locker: behind the phone's screen lock, the videos and songs moved in from Video or Browse. Tap plays (no history
 * is kept); long-press moves a file back out to Movies/MACP or Music/MACP, or deletes it for good.
 */
@Composable
fun LockerScreen(onExit: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(LockerGate.open) }
    val leave = { LockerGate.open = false; onExit() }
    BackHandler(onBack = leave)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> LockerGate.playing = false
                Lifecycle.Event.ON_STOP -> if (!LockerGate.playing && (context as? Activity)?.isChangingConfigurations != true) {
                    LockerGate.open = false
                    open = false
                }
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    if (!Locker.supported || !context.hasScreenLock()) {
        LockerMessage(
            if (!Locker.supported) "The Locker needs Android 11 or newer." else "Set a screen lock first",
            if (!Locker.supported) "This phone's Android can't move files out of the gallery in one step, which the Locker relies on."
            else "The Locker opens behind your phone's own lock: a PIN, pattern or password (with fingerprint or face if you use them).",
            action = if (Locker.supported) "Open security settings" to { context.startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)) } else null,
            onBack = leave,
            modifier = modifier,
        )
        return
    }
    if (!open) {
        val unlock = { if (Build.VERSION.SDK_INT >= 30) context.askScreenLock { ok -> if (ok) { LockerGate.open = true; open = true } } }
        LaunchedEffect(Unit) { unlock() }
        LockerMessage("The Locker is locked", "Unlock with your screen lock to see your private videos.", "Unlock" to unlock, leave, modifier)
        return
    }

    var refresh by remember { mutableIntStateOf(0) }
    val items by produceState<List<LocalItem>?>(null, refresh) { value = Locker.list(context) }
    var menu by remember { mutableStateOf<LocalItem?>(null) }
    var confirmDelete by remember { mutableStateOf<LocalItem?>(null) }
    LazyColumn(modifier, contentPadding = bottomPad) {
        item { BackHeader("Locker", "Only on this phone · uninstalling MACP deletes these", leave) }
        val list = items
        when {
            list == null -> item { LoadingRow() }
            list.isEmpty() -> item { EmptyState("Nothing locked yet", "Long-press videos in Video or Browse, then ⋮ → Move to Locker.") }
            else -> items(list, key = { it.path }) { item ->
                ListRow(
                    item.title, formatSize(item.sizeBytes),
                    onClick = {
                        LockerGate.playing = true
                        context.startActivity(PlayerActivity.intent(context, list.map { it.uri }, list.map { it.title }, list.indexOf(item)))
                    },
                    onLongClick = { menu = item },
                    leading = { LocalThumb(item.path, item.kind, Modifier.size(width = 78.dp, height = 44.dp).clip(MaterialTheme.shapes.small)) },
                )
            }
        }
    }
    menu?.let { item ->
        AlertDialog(
            onDismissRequest = { menu = null },
            title = { Text(item.title) },
            text = { Text("Move it back to ${if (item.kind == app.macp.data.MediaKind.AUDIO) "Music" else "Movies"}/MACP, where the gallery and other apps can see it, or delete it for good.") },
            confirmButton = {
                TextButton(onClick = {
                    menu = null
                    scope.launch {
                        runCatching { Locker.moveOut(context, item) }
                            .onSuccess { Toast.makeText(context, "Moved out of the Locker", Toast.LENGTH_SHORT).show(); AppEvents.resumed.value++ }
                            .onFailure { Toast.makeText(context, "Couldn't move it: ${it.message}", Toast.LENGTH_LONG).show() }
                        refresh++
                    }
                }) { Text("Move out") }
            },
            dismissButton = { TextButton(onClick = { menu = null; confirmDelete = item }) { Text("Delete", color = Cinema.Danger) } },
            containerColor = Cinema.PanelHigh,
        )
    }
    confirmDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete “${item.title}”?") },
            text = { Text("It's deleted from the Locker for good. There's no other copy, so this can't be undone.") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = null; scope.launch { Locker.delete(item); refresh++ } }) { Text("Delete", color = Cinema.Danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
            containerColor = Cinema.PanelHigh,
        )
    }
}

@Composable
private fun LockerMessage(title: String, body: String, action: Pair<String, () -> Unit>?, onBack: () -> Unit, modifier: Modifier) {
    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(28.dp), verticalArrangement = Arrangement.Center) {
            IconTile(Icons.Rounded.Lock, size = 64.dp)
            Spacer(Modifier.height(20.dp))
            Text(title, style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(6.dp))
            Text(body, style = MaterialTheme.typography.bodyLarge, color = Cinema.TextDim)
            action?.let { (label, run) ->
                Spacer(Modifier.height(24.dp))
                PrimaryButton(label, onClick = run)
            }
        }
        IconButton(onClick = onBack, modifier = Modifier.padding(8.dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
    }
}

/**
 * "Move to Locker" for selected files: checks the phone can (Android 11+, a screen lock), warns once that uninstalling
 * MACP deletes locked files, copies them in, then deletes the originals through Android's dialog. Refusing the dialog
 * removes the copies again, so every file stays in exactly one place. [onMoved] runs after a completed move.
 */
@Composable
fun rememberMoveToLocker(onMoved: () -> Unit): (List<LocalItem>) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Copies waiting on the delete dialog; saved, so a refused dialog still cleans up after the screen is recreated.
    var pending by rememberSaveable { mutableStateOf<List<String>?>(null) }
    var notice by remember { mutableStateOf<List<LocalItem>?>(null) }
    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    val deleteOriginals = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val copies = pending?.map(::File) ?: return@rememberLauncherForActivityResult
        pending = null
        if (result.resultCode == Activity.RESULT_OK) {
            toast("Moved ${if (copies.size == 1) "it" else "${copies.size} files"} to the Locker")
            AppEvents.resumed.value++
            onMoved()
        } else scope.launch {
            Locker.discard(copies)
            toast("Not moved: the originals were kept")
        }
    }
    fun move(items: List<LocalItem>) = scope.launch {
        // The originals must be deletable through the dialog before anything is copied.
        val uris = items.mapNotNull { it.contentUri?.let(Uri::parse) }.takeIf { it.size == items.size }
            ?: LocalMedia.contentUrisFor(context, items.map { it.path })
        if (uris.size != items.size) return@launch toast("Only videos and music Android knows about can be locked; some of these aren't.")
        toast("Locking ${if (items.size == 1) "it" else "${items.size} files"}…")
        val copies = runCatching { Locker.copyIn(context, items) }.getOrElse { return@launch toast(it.message ?: "Couldn't lock them") }
        val sender = mediaDeleteRequest(context, uris)
        if (sender == null) {
            Locker.discard(copies)
            return@launch toast("Couldn't move them")
        }
        pending = copies.map { it.path }
        deleteOriginals.launch(IntentSenderRequest.Builder(sender).build())
    }
    notice?.let { items ->
        DismissibleNotice(
            "Before you lock videos",
            "Locked files move into MACP's private storage and open with your screen lock. If you uninstall MACP or clear its " +
                "storage, they are deleted for good — move them out of the Locker first.",
            "Lock",
            onConfirm = { dont -> if (dont) Settings.lockerNoticeAck = true; notice = null; move(items) },
            onCancel = { notice = null },
        )
    }
    return { items ->
        when {
            items.isEmpty() -> toast("Pick videos or songs to lock.")
            !Locker.supported -> toast("The Locker needs Android 11 or newer.")
            !context.hasScreenLock() -> toast("Set a screen lock (PIN, pattern or password) first: the Locker opens behind it.")
            Settings.lockerNoticeAck -> move(items)
            else -> notice = items
        }
    }
}
