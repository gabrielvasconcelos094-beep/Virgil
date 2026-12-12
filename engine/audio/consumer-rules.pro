# ONNX Runtime chama classes Java pelo JNI (nomes e campos precisam sobreviver ao R8).
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
