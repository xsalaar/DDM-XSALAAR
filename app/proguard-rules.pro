# R8 rules for DDM.
#
# Most of the app shrinks safely. What follows is everything that is reached by name at runtime -
# through JNI, reflection or a service loader - which R8 cannot see and would otherwise delete or
# rename. Each block says why it is here, so it can be revisited rather than cargo-culted.

# ---- Kotlin / coroutines -------------------------------------------------------------------------
-dontwarn kotlinx.coroutines.**
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }
# Coroutines picks its main dispatcher through a service loader.
-keep class kotlinx.coroutines.android.AndroidDispatcherFactory { *; }
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory

# ---- libtorrent4j --------------------------------------------------------------------------------
# The whole binding is called from native code. Renaming any of it breaks the torrent engine at
# runtime with an UnsatisfiedLinkError that points nowhere useful.
-keep class org.libtorrent4j.** { *; }
-keep class com.frostwire.** { *; }
-dontwarn org.libtorrent4j.**

# ---- The video engine (yt-dlp + FFmpeg wrapper) --------------------------------------------------
# It unpacks and runs Python at runtime and maps JSON onto these classes by field name, so both the
# names and the members have to survive.
-keep class com.yausername.** { *; }
-dontwarn com.yausername.**

# ---- Media3 / ExoPlayer --------------------------------------------------------------------------
# Renderers, extractors and data sources are instantiated reflectively by name.
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# ---- OkHttp / Okio -------------------------------------------------------------------------------
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase

# ---- Apache Commons Compress ---------------------------------------------------------------------
# Archive formats are found through a service loader; XZ is optional and warns when absent.
-keep class org.apache.commons.compress.** { *; }
-dontwarn org.apache.commons.compress.**
-dontwarn org.tukaani.xz.**

# ---- ZXing ---------------------------------------------------------------------------------------
-keep class com.journeyapps.barcodescanner.** { *; }
-keep class com.google.zxing.** { *; }
-dontwarn com.google.zxing.**

# ---- DDM's own saved state -----------------------------------------------------------------------
# Tasks, settings and site rules are written to disk as JSON and read back by field name. Obfuscating
# these would quietly lose every saved download the first time someone installed a release build.
-keep class com.dedseec.ddm.data.** { *; }
-keepclassmembers class com.dedseec.ddm.data.** { <fields>; }

# Enum values are looked up by name when that state is read back.
-keepclassmembers enum com.dedseec.ddm.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# The ad adapter is chosen at runtime, so whichever one is plugged in must keep its name.
-keep class * implements com.dedseec.ddm.ads.AdNetwork { *; }

# ---- Android plumbing ----------------------------------------------------------------------------
# Views built from XML, and anything the system creates for us.
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.appwidget.AppWidgetProvider
-keepclassmembers class * extends android.webkit.WebChromeClient { public void *(android.webkit.WebView, java.lang.String); }
# @JavascriptInterface methods, should any ever be added.
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }

# ---- Crash reports worth reading -----------------------------------------------------------------
-keepattributes SourceFile,LineNumberTable,Signature,*Annotation*,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile
