# MyReader has no reflection, serialization or JNI of its own, so no keep rules are
# needed beyond the defaults shipped by AndroidX.

# Strip any logging that a future change might add by mistake. Logs can leak
# file names or document text to anyone holding READ_LOGS (for example adb).
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
    public static int wtf(...);
    public static int println(...);
}
