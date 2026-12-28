# What only jni.cpp uses, by name. R8 cannot see that. testclips/shipping_tests.py finds what is missing here.
-keepclasseswithmembers,includedescriptorclasses class app.reelseam.engine.** { native <methods>; }
-keep class app.reelseam.engine.EngineException { <init>(java.lang.String); }
-keep class app.reelseam.engine.PhoneDecoderException { <init>(java.lang.String); }
-keep interface app.reelseam.engine.Progress { boolean onProgress(double); }
-keep interface app.reelseam.engine.ImageOpener { int open(int); }
