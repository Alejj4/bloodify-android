# Keep all JNI entry points and Kotlin callbacks invoked from native C++ / Blood ARM64 core
-keep class com.bloodify.android.core.BloodifyNative { *; }
-keep class com.bloodify.android.core.NetBridge { *; }
-keep class com.bloodify.android.core.SpotifyWebPlayerEngine { *; }
-keep class com.bloodify.android.core.SpotifyWebPlayerEngine$* { *; }
-keep class com.bloodify.android.audio.BloodifyPlaybackService { *; }
-keep class com.bloodify.android.BloodifyApp { *; }
-keep class com.bloodify.android.MainActivity { *; }

# Keep @JavascriptInterface callbacks for the embedded Spotify Web Playback SDK WebView
-keepattributes *Annotation*,JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Keep OkHttp / Okio reflection & optional platform classes cleanly
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-keepattributes Signature,InnerClasses,EnclosingMethod
