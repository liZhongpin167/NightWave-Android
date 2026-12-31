-keep class io.github.lizhongpin167.nightwave.provider.kugou.KgAccount { public <init>(android.app.Application); }
-keep class net.schmizz.** { *; }
-keep class com.hierynomus.** { *; }
-keep class org.bouncycastle.** { *; }
-dontwarn javax.naming.**
-dontwarn org.ietf.jgss.**
-dontwarn javax.security.sasl.**
-dontwarn org.slf4j.impl.**
# JVM-only optional expression filters and Kerberos auth are not used on Android.
-dontwarn javax.el.**
-dontwarn javax.security.auth.login.LoginContext

# Never ship diagnostic logging in minified builds.
-assumenosideeffects class android.util.Log {
    public static *** v(...);
    public static *** d(...);
    public static *** i(...);
}

# Gson's shelf snapshot needs typed lists and stable field names across builds.
-keepattributes Signature,RuntimeVisibleAnnotations
-keep class io.github.lizhongpin167.nightwave.orbit.LibrarySnapshot { *; }
-keep class io.github.lizhongpin167.nightwave.orbit.Shelf { *; }
-keep class io.github.lizhongpin167.nightwave.orbit.Row { *; }
-keep class io.github.lizhongpin167.nightwave.orbit.CachedShelf { *; }
