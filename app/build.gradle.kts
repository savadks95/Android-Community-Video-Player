import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import java.util.Base64
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Telegram API credentials live in the git-ignored local.properties (telegram.apiId / telegram.apiHash).
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.reader()?.use { load(it) }
}
fun localProp(key: String): String =
    localProps.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() }
        ?: error("Missing $key in local.properties. Get it from https://my.telegram.org")
val telegramApiId = localProp("telegram.apiId").also { require(it.all(Char::isDigit)) { "telegram.apiId must be a number" } }
val telegramApiHash = localProp("telegram.apiHash")
// Optional: an OpenSubtitles.com API key (https://www.opensubtitles.com/consumers) turns on online subtitle search.
val openSubtitlesApiKey = localProps.getProperty("opensubtitles.apiKey")?.trim().orEmpty()
// Optional: extra online-subtitle providers. Wyzie (https://sub.wyzie.io/redeem) searches by TMDb/IMDB id;
// SubDL (https://subdl.com profile → API Key) searches by title. SubVault (Addic7ed proxy) needs no key.
val wyzieApiKey = localProps.getProperty("wyzie.apiKey")?.trim().orEmpty()
val subdlApiKey = localProps.getProperty("subdl.apiKey")?.trim().orEmpty()
// Optional: a TMDb API key (https://www.themoviedb.org/settings/api), the source Jellyfin uses, adds posters and details to Library.
val tmdbApiKey = localProps.getProperty("tmdb.apiKey")?.trim().orEmpty()
// Optional: a real release key (keytool -genkeypair, kept outside git). Set release.storeFile, release.storePassword,
// release.keyAlias and release.keyPassword; without release.storeFile, release builds keep the debug key.
val releaseStoreFile = localProps.getProperty("release.storeFile")?.trim()?.takeIf { it.isNotEmpty() }?.let { rootProject.file(it) }
fun releaseProp(key: String): String =
    localProps.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() } ?: error("Missing $key in local.properties (release.storeFile is set)")

// XOR-masks a secret so it ships as base64 noise in BuildConfig, not a readable string in the APK. Reversed by
// app/src/main/java/app/macp/Secrets.kt, which MUST keep the same bytes below and Base64.NO_WRAP.
// tails: obfuscation only — the mask ships in the APK too, so this slows a casual `strings`/scraper, it does not
// stop a determined reverse-engineer. Real fix: the server proxy (tgplayer-offers.vercel.app). An empty key stays empty.
val keyMask = intArrayOf(0x5A, 0x1C, 0x77, 0x29, 0x6B, 0x3E, 0x42, 0x11)
fun maskSecret(value: String): String {
    if (value.isEmpty()) return ""
    val bytes = value.toByteArray(Charsets.UTF_8)
    for (i in bytes.indices) bytes[i] = (bytes[i].toInt() xor keyMask[i % keyMask.size]).toByte()
    return Base64.getEncoder().encodeToString(bytes)
}

android {
    namespace = "app.macp"
    // Compose 1.13 (BOM 2026.11.01) needs compileSdk 37.1+
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "app.macp"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"

        buildConfigField("int", "TELEGRAM_API_ID", telegramApiId)
        buildConfigField("String", "TELEGRAM_API_HASH", "\"${maskSecret(telegramApiHash)}\"")
        buildConfigField("String", "OPENSUBTITLES_API_KEY", "\"${maskSecret(openSubtitlesApiKey)}\"")
        buildConfigField("String", "WYZIE_API_KEY", "\"${maskSecret(wyzieApiKey)}\"")
        buildConfigField("String", "SUBDL_API_KEY", "\"${maskSecret(subdlApiKey)}\"")
        buildConfigField("String", "TMDB_API_KEY", "\"${maskSecret(tmdbApiKey)}\"")
        // Known plaintext, masked the same way: Secrets' init unmasks it and fails fast if the two sides drift.
        buildConfigField("String", "SECRET_CANARY", "\"${maskSecret("MACP")}\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        // False positive: the Cast libraries declare fragment 1.0/1.1 but it resolves to 1.3.6, and every activity using
        // registerForActivityResult is a plain ComponentActivity (no FragmentActivity), so the Fragment bug can't happen.
        disable += "InvalidFragmentVersionForActivityResult"
    }

    signingConfigs {
        if (releaseStoreFile != null) create("release") {
            storeFile = releaseStoreFile
            storePassword = releaseProp("release.storePassword")
            keyAlias = releaseProp("release.keyAlias")
            keyPassword = releaseProp("release.keyPassword")
        }
    }

    buildTypes {
        // tails: with no release key in local.properties, release is signed with the public debug key (the owner's
        // choice, so it installs over debug builds and keeps their data). Anyone holding that key can sign an update
        // that reads the app's data, Telegram login included, so set a real key before sharing builds (one reinstall).
        release {
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            // R8: shrink + obfuscate app code (also scrambles Secrets as its doc intends). Keep rules for
            // TDLib's JNI and the SSH/SMB reflection live in proguard-rules.pro. Test a release build on a
            // device (Telegram playback, SFTP, SMB) before shipping: there are no tests to catch JNI breakage.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    // The BouncyCastle jars (via smbj/sshj) each carry the same licence files. The notices the app must ship
    // are in res/raw/third_party_notices.txt (More > Open-source licences), not META-INF.
    packaging {
        resources.excludes += setOf("META-INF/LICENSE.md", "META-INF/NOTICE.md", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// smbj (bcprov 1.85.2) and sshj (bcpkix/bcutil 1.84) pull different BouncyCastle releases, and classes moved
// between those jars in 1.85: keep every BouncyCastle module on one release.
configurations.configureEach {
    resolutionStrategy.eachDependency { if (requested.group == "org.bouncycastle") useVersion("1.86") }
}

// Every library group the release APK ships must be credited in the in-app notices: a new dependency fails the
// build until res/raw/third_party_notices.txt names its group on a "Maven:" line (or a parent as "androidx.*").
// tails: checks Maven groups only. Native libs, the font and Google's bundled third_party_licenses are curated by
// hand; refresh them when those versions change (see wiki/licensing-patent-risk.md).
val checkLicenseNotices by tasks.registering {
    val notices = layout.projectDirectory.file("src/main/res/raw/third_party_notices.txt")
    val groups = configurations.named("releaseRuntimeClasspath").map { cfg ->
        cfg.incoming.resolutionResult.allComponents.mapNotNull { (it.id as? ModuleComponentIdentifier)?.group }.toSortedSet()
    }
    inputs.file(notices)
    inputs.property("groups", groups)
    doLast {
        val credited = notices.asFile.readLines().filter { it.startsWith("Maven: ") }
            .flatMap { it.removePrefix("Maven: ").split(", ") }
        val missing = groups.get().filterNot { g ->
            credited.any { c -> c == g || (c.endsWith(".*") && g.startsWith(c.dropLast(1))) }
        }
        check(missing.isEmpty()) { "No licence notice for $missing: credit them in ${notices.asFile}" }
    }
}
tasks.named("preBuild") { dependsOn(checkLicenseNotices) }

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.extended)
    implementation(libs.activity.compose)
    implementation(libs.androidx.annotation)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.media3.session)
    implementation(libs.media3.hls)
    implementation(libs.media3.dash)
    implementation(libs.media3.cast)
    implementation(libs.media3.transformer)
    implementation(libs.smbj)
    implementation(libs.commons.net)
    implementation(libs.sshj)
    testImplementation(libs.junit)
    testImplementation(libs.json)
}
