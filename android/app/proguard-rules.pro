# WebRTC native JNI bindings
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**

# Keep AndroidViewModel reflective constructor
-keep class io.extend.android.MainViewModel {
    public <init>(android.app.Application);
}

# Strip verbose debug logs in release builds so no accidental chatter remains
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
