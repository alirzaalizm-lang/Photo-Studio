# JNI: the Rust library binds these by name (Java_com_graphix_studio_engine_NativeBridge_*).
-keep class com.graphix.studio.engine.NativeBridge { native <methods>; *; }
-keepclasseswithmembernames class * { native <methods>; }
