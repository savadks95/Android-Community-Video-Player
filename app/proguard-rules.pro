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

# Media3 and commons-net ship their own consumer rules / use no reflection, so they need nothing here.
