# WebRTC and Chromium jni_zero native JNI bindings
-keep class org.webrtc.** { *; }
-keep interface org.webrtc.** { *; }
-dontwarn org.webrtc.**

-keep class org.jni_zero.** { *; }
-keep interface org.jni_zero.** { *; }
-dontwarn org.jni_zero.**

-keepclasseswithmembers class * {
    @org.webrtc.CalledByNative <methods>;
    @org.jni_zero.CalledByNative <methods>;
    @org.jni_zero.CalledByNativeUnchecked <methods>;
    @org.jni_zero.AccessedByNative <fields>;
}

-keep class * implements org.webrtc.VideoDecoderFactory { *; }
-keep class * implements org.webrtc.VideoDecoder { *; }
-keep class * implements org.webrtc.PeerConnection$Observer { *; }
-keep class * implements org.webrtc.SdpObserver { *; }
-keep class * implements org.webrtc.VideoSink { *; }
-keep class * implements org.webrtc.RTCStatsCollectorCallback { *; }

# Keep AndroidViewModel reflective constructor
-keep class io.extend.android.MainViewModel {
    public <init>(android.app.Application);
}

# Strip verbose debug logs in release builds so no accidental chatter remains
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
