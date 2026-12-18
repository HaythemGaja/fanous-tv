# The trailer page calls back into this object through JavaScript.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
# Views named in layouts, and the services named in the manifest, are kept by AAPT's own rules.

# Started by name through the debugging connection, outside the app (RemoteKeys).
-keep class com.nareshjagriya.tvtown.KeyHelper { public static void main(java.lang.String[]); }
