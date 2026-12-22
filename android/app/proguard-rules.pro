# Media3 ships its own consumer ProGuard rules; only keep HLS entry point if invoked reflectively
-keep class androidx.media3.exoplayer.hls.HlsMediaSource$Factory { *; }

# Strip verbose, debug, and info Android logs in release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
