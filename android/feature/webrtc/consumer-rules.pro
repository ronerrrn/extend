# Keep WebRTC and Chromium jni_zero classes/methods accessed via JNI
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
