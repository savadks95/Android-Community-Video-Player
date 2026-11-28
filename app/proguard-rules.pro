# R8 keep rules for the release build (isMinifyEnabled). Without these, name-based JNI and
# reflection in the Telegram, SSH and SMB stacks break at runtime, not at build time.

# TDLib: libtdjni.so drives org.drinkless.tdlib by JNI, looking up these classes, their fields
# and constructors by name to build TdApi.* objects and read query results. Any rename or removal
# breaks Telegram completely. Keep the whole package and its native methods.
-keep class org.drinkless.tdlib.** { *; }
-keepclasseswithmembernames,includedescriptorclasses class org.drinkless.tdlib.** {
    native <methods>;
}

# SFTP (sshj / net.schmizz) and SMB (smbj / com.hierynomus) resolve ciphers, MACs and providers
# through BouncyCastle by reflection, and smbj dispatches events by annotation. Keep them whole
# and silence warnings for their optional, unused transitive deps.
# tails: broad keep, ceiling = shrinking these libs. Narrow to mapping-verified rules only after an
# on-device SFTP + SMB test confirms which classes R8 may safely drop.
-keep class org.bouncycastle.** { *; }
-keep class net.schmizz.** { *; }
-keep class com.hierynomus.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn net.schmizz.**
-dontwarn com.hierynomus.**
-dontwarn org.slf4j.**
-dontwarn javax.annotation.**
# smbj's event bus (mbassador) has an optional EL-expression filter on javax.el, absent on Android
# and unused by smbj. Without this R8 fails the release build on the missing classes.
-dontwarn javax.el.**

# Media3 decoder extensions: our own copies of the ffmpeg/av1 packages (not Media3's AARs, so its
# consumer rules for them don't apply). libffmpegJNI.so / libdav1dJNI.so look up these classes,
# their native methods and Java callbacks (growOutputBuffer, releaseInputBuffer) and the buffer
# fields/methods they fill (data, width, yuvStrides, initForYuvFrame, ...) by name in JNI_OnLoad.
# Without this R8 strips them and FFmpeg audio (Dolby/DTS/TrueHD) and AV1 video fail in release.
# tails: broad keep, ceiling = a few KB of unshrunk decoder code. Narrow to the JNI-named members
# only if size matters; check app/build/outputs/mapping/release/usage.txt after.
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-keep class androidx.media3.decoder.av1.** { *; }
-keep class androidx.media3.decoder.Buffer { *; }
-keep class androidx.media3.decoder.DecoderInputBuffer { *; }
-keep class androidx.media3.decoder.SimpleDecoderOutputBuffer { *; }
-keep class androidx.media3.decoder.VideoDecoderOutputBuffer { *; }

# The rest of Media3 and commons-net ship their own consumer rules / use no reflection.
