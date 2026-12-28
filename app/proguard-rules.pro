# TDLib: the native library finds these classes and fields by name, so keep them all.
-keep class org.drinkless.tdlib.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Keep real class and method names, so crash reports stay readable.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable
