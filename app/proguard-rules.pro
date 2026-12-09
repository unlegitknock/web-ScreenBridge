# WebRTC is called from native code via JNI; keep it intact.
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**
# Accessibility service and other manifest entries are kept by AAPT automatically.
-keepattributes *Annotation*
