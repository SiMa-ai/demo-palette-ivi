# Keep no app classes wholesale: Compose and OkHttp ship their own consumer rules.

# JNI accesses configuration fields by name.
-keep class com.k2fsa.sherpa.onnx.** { *; }
