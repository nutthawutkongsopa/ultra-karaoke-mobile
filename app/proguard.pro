# called from Rust by name
-keep class io.github.nutthawutkongsopa.ultrakaraoke.player.MainActivity { public java.lang.String *(...); }
# JavaScript engine of NewPipe Extractor
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.**
-dontwarn java.beans.**
-dontwarn javax.script.**
-dontwarn com.google.re2j.**
