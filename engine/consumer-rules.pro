# What only jni.cpp uses, by name. R8 cannot see that. testclips/shipping_tests.py finds what is missing here.
-keepclasseswithmembers,includedescriptorclasses class app.avidmuxport.engine.** { native <methods>; }
-keep class app.avidmuxport.engine.EngineException { <init>(java.lang.String); }
-keep class app.avidmuxport.engine.PhoneDecoderException { <init>(java.lang.String); }
-keep interface app.avidmuxport.engine.Progress { boolean onProgress(double); }
-keep interface app.avidmuxport.engine.ImageOpener { int open(int); }
