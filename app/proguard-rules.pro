# Keep JNI & sherpa-onnx native bridge classes
-keep class com.subforge.app.engine.translate.LlamaNativeBridge { *; }
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keepattributes *Annotation*
-keep class kotlinx.serialization.** { *; }
