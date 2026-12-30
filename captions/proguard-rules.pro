# The code is public, so shorter names would only make crash reports unreadable.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable
# What only jni.cpp uses, by name.
-keepclasseswithmembers,includedescriptorclasses class app.reelseam.captions.** { native <methods>; }
-keep class app.reelseam.captions.EngineException { <init>(java.lang.String); }
-keepclassmembers class * implements app.reelseam.captions.Native$Job { <methods>; }
