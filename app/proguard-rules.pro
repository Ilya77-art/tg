# R8 здесь нужен ради размера (неиспользуемый код Compose и иконок), а не ради запутывания:
# имена классов сохраняем, чтобы всё, что библиотеки ищут по имени, продолжало работать.
-dontobfuscate

# MediaPipe Tasks: нативный код (JNI) и графы обращаются к классам по именам.
-keep class com.google.mediapipe.** { *; }
-keep class com.google.protobuf.** { *; }
# LiteRT (распознавание еды): нативный код создаёт объекты Kotlin-обёртки по именам классов.
-keep class com.google.ai.edge.litert.** { *; }
-keep class org.tensorflow.lite.** { *; }
# Flogger (логи MediaPipe) выбирает бэкенд по имени класса.
-keep class com.google.common.flogger.** { *; }

-dontwarn com.google.mediapipe.**
-dontwarn com.google.ai.edge.litert.**
-dontwarn org.tensorflow.lite.**
-dontwarn com.google.protobuf.**
-dontwarn com.google.auto.value.**
-dontwarn javax.annotation.**
-dontwarn com.google.errorprone.annotations.**
