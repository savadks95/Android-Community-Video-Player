package app.tgplayer.data

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/** Hidden extras a Redeem Code (More → Redeem code) switches on. Each has its own on/off toggle in More. */
enum class Unlock(val title: String, val note: String) {
    SEASONS("Seasonal effects", "Snow and reindeer in winter, petals in spring, fireflies in summer, leaves in autumn. They settle on cards and scatter when you tap or scroll."),
    RADIO("Internet radio", "A Radio chip in the Music tab: popular stations near you, search and favourites, from the free Radio Browser directory."),
}

/**
 * Redeemed codes, kept as the [Unlock] names in an encrypted file ([SecretBox], AES-256-GCM, AndroidKeyStore key).
 * The codes themselves are never in the APK: only a salted PBKDF2 hash of each ([hash], shared with TelegramLock).
 */
object Unlocks {
    private lateinit var file: AtomicFile

    /** What's been redeemed so far; the More screen and the seasonal layer re-read on it. */
    val unlocked = MutableStateFlow<Set<Unlock>>(emptySet())
    /** Bumped when an extra's toggle flips, so the effect layer starts or stops at once. */
    val toggles = MutableStateFlow(0)

    fun init(context: Context) {
        if (::file.isInitialized) return
        file = AtomicFile(File(context.filesDir, "unlocks.bin"))
        val stored = runCatching { SecretBox.decrypt(file.readFully().toString(Charsets.UTF_8)) }.getOrDefault("")
        unlocked.value = stored.split('\n').mapNotNull { name -> Unlock.entries.find { it.name == name } }.toSet()
    }

    /** Whether [u] is redeemed and switched on. */
    fun active(u: Unlock) = u in unlocked.value && when (u) {
        Unlock.SEASONS -> Settings.seasonalEffects
        Unlock.RADIO -> Settings.internetRadio
    }

    /** Toggle target for More's switch rows: writes the setting and wakes the effect layer. */
    var seasonsOn: Boolean
        get() = Settings.seasonalEffects
        set(value) { Settings.seasonalEffects = value; toggles.value++ }
    var radioOn: Boolean
        get() = Settings.internetRadio
        set(value) { Settings.internetRadio = value; toggles.value++ }

    /** The extra [code] unlocks (trimmed, any case), or null for an unknown code. Off the main thread: PBKDF2 is slow on purpose. */
    suspend fun match(code: String): Unlock? = withContext(Dispatchers.Default) { unlockFor(code) }

    /** Records [u] as redeemed and switches it on. Returns false if it was already unlocked. */
    suspend fun redeem(u: Unlock): Boolean = withContext(Dispatchers.IO) {
        if (u in unlocked.value) return@withContext false
        val next = unlocked.value + u
        val out = file.startWrite()
        try {
            out.write(SecretBox.encrypt(next.joinToString("\n") { it.name }).toByteArray(Charsets.UTF_8))
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out) // keep the old file whole; the unlock just isn't saved
            throw e
        }
        when (u) {
            Unlock.SEASONS -> Settings.seasonalEffects = true
            Unlock.RADIO -> Settings.internetRadio = true
        }
        unlocked.value = next
        toggles.value++
        true
    }
}

// tails: obfuscation-grade secrecy. A short dictionary-word code under a public salt can be brute-forced by anyone
// who decompiles the APK; that's fine for an Easter egg. Upgrade if a code ever gates something of value: check it
// server-side instead.
private val CODE_SALT = "d2da0ec3ad4a7378d99f2553b9d4b1e1".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
private const val CODE_ITERATIONS = 20_000
private val CODE_HASHES = mapOf(
    "cbdf7c31d06c7d79b21dcbb51897e9655496f7fea6c4f3e8a00ec961b936c093" to Unlock.SEASONS,
    "a4c848f18d9ae3b95fc50ce761d8952746c033d3ebf729fae4b0286295d8af0c" to Unlock.RADIO,
)

/** Pure lookup behind [Unlocks.match]: normalises [code] and compares its salted hash, so it runs in JVM tests. */
internal fun unlockFor(code: String): Unlock? {
    val clean = code.trim().lowercase()
    if (clean.isEmpty() || clean.length > 64) return null // bound the work on pasted junk
    return CODE_HASHES[hash(clean, CODE_SALT, CODE_ITERATIONS).joinToString("") { "%02x".format(it) }]
}
