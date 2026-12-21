# Keep the small application API stable for instrumentation against the exact release APK.
# Dependency code, unused icon families, and unused resources remain shrinkable.
-keep class tw.eric.streampocket.** { *; }
# AndroidX Test accesses this shared dependency when instrumenting a release APK.
-keep class androidx.tracing.** { *; }
# Shared public runtime APIs used by the separate instrumented test APK. Keeping
# these small libraries makes the shipped APK directly testable after shrinking.
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class androidx.lifecycle.** { *; }
-keep class androidx.activity.** { *; }
-keep class androidx.compose.runtime.** { *; }
-keep class coil.** { *; }
# Commons Compress 1.12 registers ZIP extra fields via Class.newInstance().
# These constructors are required on FIRST extraction of Python/FFmpeg.
-keep class org.apache.commons.compress.archivers.zip.** implements org.apache.commons.compress.archivers.zip.ZipExtraField {
    public <init>();
}
