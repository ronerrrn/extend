# WebRTC native JNI bindings
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**

# Strip verbose debug logs in release builds so no accidental chatter remains
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
