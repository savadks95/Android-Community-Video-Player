package app.tgplayer

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import app.tgplayer.data.Settings
import app.tgplayer.ui.AccountSafetyNotice
import app.tgplayer.ui.Cinema
import app.tgplayer.ui.LogoMark
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale
import org.drinkless.tdlib.TdApi

/**
 * Telegram answers with these when it rejects the app itself, not this user: our api_id was revoked
 * (e.g. after an unanswered API-terms notice) or rate-limited. A raw code would read like the user's fault.
 */
private fun loginError(e: TdException): String = when (e.message) {
    "API_ID_INVALID", "API_ID_PUBLISHED_FLOOD" ->
        "Telegram isn't accepting sign-ins from this version of TG Player. Update the app, or try again later."
    else -> e.message
}

/** Phone -> code -> 2FA password. TDLib drives the steps through [state]. */
@Composable
fun LoginScreen(state: TdApi.AuthorizationState?, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var changingNumber by remember { mutableStateOf(false) }
    var safetyAck by rememberSaveable { mutableStateOf(false) }
    // Second gate after the safety notice: offer the user their own Telegram API details before the phone login.
    // Skipped once they've chosen (or already saved custom details). [showApiScreen] replaces the login steps.
    var credsChosen by rememberSaveable { mutableStateOf(Settings.telegramApiId != 0) }
    var showApiScreen by rememberSaveable { mutableStateOf(false) }
    var apiRejected by remember { mutableStateOf(false) }
    LaunchedEffect(state?.javaClass) { error = null }

    fun submit(request: TdApi.Function<TdApi.Ok>) {
        scope.launch {
            busy = true
            error = null
            try {
                Telegram.send(request)
                changingNumber = false
            } catch (e: TdException) {
                val custom = Settings.telegramApiId != 0 && Settings.telegramApiHash.isNotBlank()
                apiRejected = custom && (e.message == "API_ID_INVALID" || e.message == "API_ID_PUBLISHED_FLOOD")
                error = if (apiRejected)
                    "Telegram didn't accept these API details. Check your api_id and api_hash, or go back to the app's built-in ones."
                else loginError(e)
            } finally {
                busy = false
            }
        }
    }

    Column(
        modifier
            .fillMaxSize()
            .background(Brush.radialGradient(listOf(Cinema.AccentFill.copy(alpha = 0.30f), Color.Transparent), radius = 900f))
            .padding(28.dp)
            .imePadding(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start,
    ) {
        LogoMark(64.dp)
        Spacer(Modifier.height(20.dp))
        Text("TG Player", style = MaterialTheme.typography.displaySmall)
        Spacer(Modifier.height(6.dp))
        Text(
            "Stream every video and song in your Telegram chats. Log in with your Telegram account to start.\n\n" +
                "TG Player is an unofficial app built on the Telegram API.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(36.dp))
        if (showApiScreen) {
            ApiDetailsStep(
                busy = busy,
                onContinue = { id, hash ->
                    Settings.telegramApiId = id
                    Settings.telegramApiHash = hash
                    showApiScreen = false
                    credsChosen = true
                    error = null
                    apiRejected = false
                    scope.launch {
                        busy = true
                        Telegram.restart() // re-send SetTdlibParameters with the new api_id/api_hash
                        busy = false
                    }
                },
                onBack = { showApiScreen = false }, // reopens the recommend dialog so Defaults is still an option
            )
        } else when {
            state is TdApi.AuthorizationStateWaitPhoneNumber || (changingNumber && state is TdApi.AuthorizationStateWaitCode) ->
                PhoneStep(busy) { submit(TdApi.SetAuthenticationPhoneNumber(it, null)) }

            state is TdApi.AuthorizationStateWaitCode -> {
                Text(codeSentTo(state.codeInfo), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(16.dp))
                InputStep("Code", "Log in", KeyboardType.Number, busy) { submit(TdApi.CheckAuthenticationCode(it)) }
                TextButton(onClick = { changingNumber = true }, enabled = !busy) { Text("Use a different number") }
            }

            state is TdApi.AuthorizationStateWaitPassword -> {
                Text("Your account has two-step verification.", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(16.dp))
                val label = if (state.passwordHint.isNullOrEmpty()) "Password" else "Password (hint: ${state.passwordHint})"
                InputStep(label, "Log in", KeyboardType.Password, busy, secret = true) {
                    submit(TdApi.CheckAuthenticationPassword(it))
                }
            }

            state == null || state is TdApi.AuthorizationStateWaitTdlibParameters ||
                state is TdApi.AuthorizationStateLoggingOut || state is TdApi.AuthorizationStateClosing ||
                state is TdApi.AuthorizationStateClosed -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))

            else -> Text(
                "This sign-in step (${state.javaClass.simpleName.removePrefix("AuthorizationState")}) isn't supported yet. " +
                    "Finish it in the official Telegram app, then open TG Player again.",
            )
        }
        error?.let {
            Spacer(Modifier.height(16.dp))
            Text(it, color = MaterialTheme.colorScheme.error)
            if (apiRejected && !showApiScreen) {
                TextButton(onClick = { showApiScreen = true; error = null; apiRejected = false }) { Text("Edit API details") }
            }
        }
    }
    when {
        !safetyAck -> AccountSafetyNotice("Telegram", onContinue = { safetyAck = true })
        !credsChosen && !showApiScreen -> RecommendOwnApiDialog(
            onDefaults = {
                val wasCustom = Settings.telegramApiId != 0
                Settings.telegramApiId = 0
                Settings.telegramApiHash = ""
                credsChosen = true
                if (wasCustom) scope.launch { busy = true; Telegram.restart(); busy = false }
            },
            onCustom = { showApiScreen = true },
        )
    }
}

/** Second login gate: recommend the user's own Telegram API details, with the shared defaults as the easy path. */
@Composable
private fun RecommendOwnApiDialog(onDefaults: () -> Unit, onCustom: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDefaults,
        title = { Text("Use your own Telegram API?") },
        text = {
            Text(
                "We've set up a secure, shared way to connect to Telegram, and it's ready to go. For the most " +
                    "reliable sign-in we recommend using your own Telegram api_id and api_hash. They're saved only " +
                    "on this device and never leave it.",
            )
        },
        confirmButton = { TextButton(onClick = onCustom) { Text("Use My Details") } },
        dismissButton = { TextButton(onClick = onDefaults) { Text("Continue with Defaults") } },
        containerColor = Cinema.PanelHigh,
    )
}

/**
 * Lets the user enter their own Telegram api_id / api_hash (from my.telegram.org). Checks the format only;
 * Telegram itself verifies they're real at the "Send code" step, which bounces back here on rejection.
 */
@Composable
private fun ApiDetailsStep(busy: Boolean, onContinue: (Int, String) -> Unit, onBack: () -> Unit) {
    var id by rememberSaveable { mutableStateOf(Settings.telegramApiId.takeIf { it != 0 }?.toString().orEmpty()) }
    var hash by rememberSaveable { mutableStateOf(Settings.telegramApiHash) }
    var invalid by remember { mutableStateOf<String?>(null) }
    var help by remember { mutableStateOf(false) }
    val colors = fieldColors()

    Text("Your Telegram API", style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(6.dp))
    Text(
        "Enter the api_id and api_hash from my.telegram.org. They stay on this device.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(16.dp))
    OutlinedTextField(
        value = id,
        onValueChange = { id = it; invalid = null },
        label = { Text("API ID") },
        singleLine = true,
        enabled = !busy,
        shape = MaterialTheme.shapes.medium,
        colors = colors,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(12.dp))
    OutlinedTextField(
        value = hash,
        onValueChange = { hash = it.trim(); invalid = null },
        label = { Text("API hash") },
        singleLine = true,
        enabled = !busy,
        shape = MaterialTheme.shapes.medium,
        colors = colors,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done),
        modifier = Modifier.fillMaxWidth(),
    )
    invalid?.let {
        Spacer(Modifier.height(8.dp))
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }
    Spacer(Modifier.height(16.dp))
    PillButton("Continue", enabled = !busy) {
        val n = id.trim().toIntOrNull()
        val h = hash.trim()
        when {
            n == null || n <= 0 -> invalid = "API ID should be a number, like 1234567."
            !h.matches(Regex("[0-9a-fA-F]{32}")) -> invalid = "API hash should be 32 letters and digits."
            else -> onContinue(n, h)
        }
    }
    Row(Modifier.fillMaxWidth()) {
        TextButton(onClick = onBack, enabled = !busy) { Text("Back") }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = { help = true }) { Text("Help") }
    }
    if (help) ApiHelpDialog(onDismiss = { help = false })
}

/** Short how-to for getting an api_id / api_hash, with a shortcut to open my.telegram.org. */
@Composable
private fun ApiHelpDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Getting your API details") },
        text = {
            Text(
                "1. Open my.telegram.org and sign in with your phone number.\n" +
                    "2. Choose \"API development tools\".\n" +
                    "3. Fill in any app title and short name, then create the app.\n" +
                    "4. Copy the api_id (a number) and api_hash (32 characters) it shows.",
            )
        },
        confirmButton = {
            TextButton(onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://my.telegram.org/apps"))) }
                onDismiss()
            }) { Text("Open my.telegram.org") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        containerColor = Cinema.PanelHigh,
    )
}

/** The amber submit pill shared by the login steps (same look as [InputStep]'s button). */
@Composable
private fun PillButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(if (enabled) Cinema.Accent else SolidColor(Cinema.PanelHigh))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (enabled) Cinema.OnAccent else Cinema.TextDim)
    }
}

/** Country dropdown (type to filter by name or code) above the number; starts on the current IP's country. */
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhoneStep(busy: Boolean, onSubmit: (String) -> Unit) {
    var countries by remember { mutableStateOf(emptyList<TdApi.CountryInfo>()) }
    var iso by rememberSaveable { mutableStateOf("") } // ISO 3166-1 alpha-2, e.g. "IN"
    var open by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        try {
            countries = Telegram.send(TdApi.GetCountries()).countries
                .filter { !it.isHidden && it.callingCodes.isNotEmpty() }
                .sortedBy { it.name }
            if (iso.isEmpty()) iso = Telegram.send(TdApi.GetCountryCode()).text
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // No list (offline, or no client in the debug demo): the number field still takes a full +91… number.
        }
        if (iso.isEmpty()) iso = Locale.getDefault().country
    }
    val selected = countries.firstOrNull { it.countryCode == iso }
    val q = query.trim().removePrefix("+")
    val shown = countries.filter {
        q.isEmpty() || it.name.contains(q, true) || it.englishName.contains(q, true) || it.callingCodes.any { c -> c.startsWith(q) }
    }

    ExposedDropdownMenuBox(open, { open = it && !busy; query = "" }) {
        OutlinedTextField(
            value = if (open) query else selected?.let { "${it.flagEmoji}  ${it.name}  +${it.callingCodes[0]}" }.orEmpty(),
            onValueChange = { query = it },
            label = { Text("Country") },
            placeholder = { Text("Search country or code") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            singleLine = true,
            enabled = !busy,
            shape = MaterialTheme.shapes.medium,
            colors = fieldColors(),
            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable).fillMaxWidth(),
        )
        ExposedDropdownMenu(open, { open = false }, containerColor = Cinema.PanelHigh) {
            shown.forEach { c ->
                DropdownMenuItem(
                    text = { Text("${c.flagEmoji}  ${c.name}") },
                    trailingIcon = { Text("+${c.callingCodes[0]}", color = Cinema.TextDim) },
                    onClick = { iso = c.countryCode; open = false },
                )
            }
            if (shown.isEmpty()) DropdownMenuItem(text = { Text("No match", color = Cinema.TextDim) }, onClick = {}, enabled = false)
        }
    }
    Spacer(Modifier.height(12.dp))
    InputStep("Phone number", "Send code", KeyboardType.Phone, busy, prefix = selected?.let { "+${it.callingCodes[0]}" }, onSubmit = onSubmit)
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Cinema.AccentText,
    unfocusedBorderColor = Cinema.Line,
    focusedContainerColor = Cinema.Panel,
    unfocusedContainerColor = Cinema.Panel,
    cursorColor = Cinema.AccentText,
    focusedLabelColor = Cinema.AccentText,
)

/** [prefix] (a calling code) is shown in the field and put in front of the input, unless the input already starts with "+". */
@Composable
private fun InputStep(
    label: String,
    action: String,
    keyboardType: KeyboardType,
    busy: Boolean,
    secret: Boolean = false,
    prefix: String? = null,
    onSubmit: (String) -> Unit,
) {
    var text by rememberSaveable(label) { mutableStateOf("") }
    val password = rememberTextFieldState() // not saveable on purpose: a password shouldn't outlive the screen
    val typed = if (secret) password.text.toString() else text.trim() // passwords may legitimately contain spaces
    val value = if (prefix == null || typed.isEmpty() || typed.startsWith("+")) typed else "$prefix $typed"
    val canSubmit = !busy && value.isNotEmpty()
    val colors = fieldColors()
    if (secret) {
        OutlinedSecureTextField(
            state = password,
            label = { Text(label) },
            enabled = !busy,
            shape = MaterialTheme.shapes.medium,
            colors = colors,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            onKeyboardAction = { if (canSubmit) onSubmit(value) },
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text(label) },
            prefix = prefix?.let { { Text("$it ") } },
            singleLine = true,
            enabled = !busy,
            shape = MaterialTheme.shapes.medium,
            colors = colors,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (canSubmit) onSubmit(value) }),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    Spacer(Modifier.height(16.dp))
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(if (canSubmit || busy) Cinema.Accent else SolidColor(Cinema.PanelHigh))
            .clickable(enabled = canSubmit) { onSubmit(value) }
            .padding(vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Cinema.OnAccent, strokeWidth = 2.dp)
        else Text(action, style = MaterialTheme.typography.labelLarge, color = if (canSubmit) Cinema.OnAccent else Cinema.TextDim)
    }
}

private fun codeSentTo(info: TdApi.AuthenticationCodeInfo): String = when (info.type) {
    is TdApi.AuthenticationCodeTypeTelegramMessage -> "Telegram sent the code as a message in your Telegram app."
    is TdApi.AuthenticationCodeTypeSms, is TdApi.AuthenticationCodeTypeSmsWord,
    is TdApi.AuthenticationCodeTypeSmsPhrase -> "We sent the code by SMS to ${info.phoneNumber}."
    is TdApi.AuthenticationCodeTypeCall -> "You'll get a phone call with the code."
    is TdApi.AuthenticationCodeTypeFragment -> "Get the code on fragment.com."
    else -> "Enter the code sent to ${info.phoneNumber}."
}
