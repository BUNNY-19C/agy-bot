# Keep the app's JSON models and their generated serializers (including companions).
-keep,allowoptimization class com.bunny.agybot.data.model.** { *; }
-keep,allowoptimization class com.bunny.agybot.data.cache.CachedSnapshot* { *; }
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*

# The serialization runtime handles default companions through its bundled rules.
# Keep the coroutine Android Main dispatcher and exception handler providers.
-keep,allowoptimization class kotlinx.coroutines.android.AndroidDispatcherFactory { *; }
-keep,allowoptimization class kotlinx.coroutines.android.AndroidExceptionPreHandler { *; }

# OkHttp locates its suffix list relative to this class; Okio uses its bundled rules.
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase

# Coil 3's Android service loader uses these discoverable component interfaces.
-keep,allowoptimization class ** implements coil3.util.FetcherServiceLoaderTarget { public <init>(); }
-keep,allowoptimization class ** implements coil3.util.DecoderServiceLoaderTarget { public <init>(); }
# Kotlin typealias to android.content.Context in Coil 3.0.4.
-dontwarn coil3.PlatformContext
