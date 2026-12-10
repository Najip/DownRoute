# libxposed (modern flavor): the entry class is named in META-INF/xposed/java_init.list.
# Kept under its real name so framework logs and stack traces stay readable.
-dontwarn io.github.libxposed.annotation.**
-keep class io.github.najip.downroute.entry.ModernEntry { public <init>(); }

# XposedBridge (legacy flavor): the entry class is named in assets/xposed_init.
-keep class io.github.najip.downroute.entry.LegacyEntry { public <init>(); }
-dontwarn de.robv.android.xposed.**
