package app.macp.data

import android.content.Context
import android.content.SharedPreferences

/** User preferences (small key-value settings). Shared by the app and the playback service. */
object Settings {
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        if (!::prefs.isInitialized) prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    }

    /** App colour theme, as an [app.macp.ui.AppTheme] ordinal (0 = Cinema). */
    var theme by int("theme", 0)
    /** Now Playing arrangement, as a MusicLayout ordinal (0 = Classic). */
    var musicLayout by int("music_layout", 0)
    /** Incognito: while on, no playback history or resume positions are saved ([Store] writes become no-ops). */
    var incognito by bool("incognito", false)
    /** Streaming cache limit (Telegram + network links), in GB. */
    var cacheLimitGb by int("cache_limit_gb", 5)
    /** Download a network file to disk ahead of playback, so it keeps buffering while paused. */
    var readAhead by bool("read_ahead", true)
    /** Keep a video's sound playing after leaving the player. */
    var backgroundVideo by bool("background_video", false)
    /** Shrink to picture-in-picture when leaving a playing video. */
    var autoPip by bool("auto_pip", true)
    /** Play the next file in the folder when one ends. */
    var autoPlayNext by bool("auto_play_next", true)
    /** Resume local files and links where they were left. */
    var resume by bool("resume", true)
    var showHiddenFiles by bool("show_hidden", false)
    /** Music tab: leave out chat-app voice notes (WhatsApp, Telegram…) and clips under 30 s. */
    var hideChatAudio by bool("hide_chat_audio", true)
    /** Use FFmpeg before the phone's own audio decoders (applies the next time playback starts fresh). */
    var preferFfmpeg by bool("prefer_ffmpeg", false)
    /** Seasonal effects on the main screens, once unlocked with a code ([Unlocks]); redeeming switches it on. */
    var seasonalEffects by bool("seasonal_effects", true)
    /** The Music tab's Radio chip, once unlocked with a code ([Unlocks]); redeeming switches it on. */
    var internetRadio by bool("internet_radio", true)
    /** Radio stations starred in the Music tab's Radio page, as a JSON array ([RadioBrowser.Station]). */
    var radioFavourites: String
        get() = prefs.getString("radio_favourites", "").orEmpty()
        set(value) = prefs.edit().putString("radio_favourites", value).apply()
    /** Shorten silent stretches in the audio (ExoPlayer silence-skipping). */
    var skipSilence by bool("skip_silence", false)
    /** Even out loud and quiet parts (dynamic-range compression) so quiet dialogue stays audible. */
    var nightMode by bool("night_mode", false)
    /** Ask the display to switch to the playing video's frame rate (smoother motion; may flash on switch). */
    var matchFrameRate by bool("match_frame_rate", false)
    /** Subtitle text size as a fraction of video height (SubtitleView fractional size). */
    var subtitleScale by float("subtitle_scale", 0.0533f)
    /** Subtitle text colour (ARGB). */
    var subtitleColor by int("subtitle_color", android.graphics.Color.WHITE)
    /** Draw a translucent box behind subtitles. */
    var subtitleBox by bool("subtitle_box", false)
    /** Subtitle edge: 0 outline, 1 drop shadow, 2 none. */
    var subtitleEdge by int("subtitle_edge", 0)
    /** Equalizer ([app.macp.player.AudioFx]): on/off, band gains in dB as "g1,g2,…", preamp in dB. */
    var eqEnabled by bool("eq_enabled", false)
    var eqGains: String
        get() = prefs.getString("eq_gains", "").orEmpty()
        set(value) = prefs.edit().putString("eq_gains", value).apply()
    var eqPreamp by float("eq_preamp", 0f)
    /** URLs typed into "Network stream", newest first. */
    var recentUrls: List<String>
        get() = prefs.getString("recent_urls", "").orEmpty().split('\n').filter { it.isNotBlank() }
        set(value) = prefs.edit().putString("recent_urls", value.take(20).joinToString("\n")).apply()
    /** Audio/subtitle language last picked in the player (ISO code, "" = the file's default); new files start with it. */
    var preferredAudioLanguage: String
        get() = prefs.getString("pref_audio_lang", "").orEmpty()
        set(value) = prefs.edit().putString("pref_audio_lang", value).apply()
    var preferredSubtitleLanguage: String
        get() = prefs.getString("pref_text_lang", "").orEmpty()
        set(value) = prefs.edit().putString("pref_text_lang", value).apply()

    /** A random secret made once: the exported player trusts its private extras only on intents that carry it. */
    val playerIntentKey: String
        get() = prefs.getString("player_intent_key", null)
            ?: java.util.UUID.randomUUID().toString().also { prefs.edit().putString("player_intent_key", it).apply() }
    /** Network drives added in Browse, as a JSON array ([app.macp.local.NetworkDrives] reads it); the
     *  passwords inside are encrypted at rest ([SecretBox]). Values written before this are read as plaintext
     *  and re-encrypted on the next write. */
    var networkDrivesJson: String
        get() = SecretBox.decrypt(prefs.getString("network_drives", "[]").orEmpty())
        set(value) = prefs.edit().putString("network_drives", if (value.isEmpty()) "" else SecretBox.encrypt(value)).apply()
    /** The signed-in Jellyfin server as JSON ([Jellyfin.server]), "" when none; the token is encrypted at rest ([SecretBox]). */
    var jellyfinJson: String
        get() = SecretBox.decrypt(prefs.getString("jellyfin", "").orEmpty())
        set(value) = prefs.edit().putString("jellyfin", if (value.isEmpty()) "" else SecretBox.encrypt(value)).apply()
    /** This install's id towards Jellyfin, so the server lists it as one device across sign-ins. */
    var jellyfinDeviceId: String
        get() = prefs.getString("jellyfin_device_id", "").orEmpty()
        set(value) = prefs.edit().putString("jellyfin_device_id", value).apply()
    /** A Telegram api_id the user entered at login (from my.telegram.org); 0 means use the app's built-in one. */
    var telegramApiId by int("tg_api_id", 0)
    /** The matching api_hash, encrypted at rest ([SecretBox]); "" means use the app's built-in one. Stays on this device. */
    var telegramApiHash: String
        get() = SecretBox.decrypt(prefs.getString("tg_api_hash", "").orEmpty())
        set(value) = prefs.edit().putString("tg_api_hash", if (value.isEmpty()) "" else SecretBox.encrypt(value)).apply()
    /** Files picked from Google Drive and other cloud apps via the system picker ([app.macp.local.CloudFiles]):
     *  a JSON array of content:// URIs + display names. The OS holds the actual (persisted) read grant. */
    var driveFilesJson: String
        get() = prefs.getString("drive_files", "[]").orEmpty()
        set(value) = prefs.edit().putString("drive_files", value).apply()
    /** "Don't show again" for the Google Drive responsibility notice ([app.macp.ui.DismissibleNotice]). */
    var driveNoticeAck by bool("drive_notice_ack", false)
    /** "Don't show again" for the "a Drive file downloads fully before it plays" heads-up. */
    var driveDownloadNoticeAck by bool("drive_download_notice_ack", false)
    /** "Don't show again" for the Locker's "uninstalling MACP deletes locked files" warning. */
    var lockerNoticeAck by bool("locker_notice_ack", false)
    /** Folders the Library scans: file:// and smb:// URIs. */
    var libraryFolders: List<String>
        get() = prefs.getString("library_folders", "").orEmpty().split('\n').filter { it.isNotBlank() }
        set(value) = prefs.edit().putString("library_folders", value.distinct().joinToString("\n")).apply()
    /** Folder paths hidden from the Videos and Music lists. */
    var excludedFolders: List<String>
        get() = prefs.getString("excluded_folders", "").orEmpty().split('\n').filter { it.isNotBlank() }
        set(value) = prefs.edit().putString("excluded_folders", value.distinct().joinToString("\n")).apply()

    private fun int(key: String, default: Int) = object : kotlin.properties.ReadWriteProperty<Any?, Int> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = prefs.getInt(key, default)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Int) = prefs.edit().putInt(key, value).apply()
    }

    private fun bool(key: String, default: Boolean) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = prefs.getBoolean(key, default)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) = prefs.edit().putBoolean(key, value).apply()
    }

    private fun float(key: String, default: Float) = object : kotlin.properties.ReadWriteProperty<Any?, Float> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = prefs.getFloat(key, default)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Float) = prefs.edit().putFloat(key, value).apply()
    }
}
