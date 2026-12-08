# R8 здесь нужен ради размера (неиспользуемый код Compose и иконок), а не ради запутывания:
# имена классов сохраняем, чтобы всё, что библиотеки ищут по имени, продолжало работать.
-dontobfuscate

# MediaPipe Tasks: нативный код (JNI) и графы обращаются к классам по именам.
-keep class com.google.mediapipe.** { *; }
-keep class com.google.protobuf.** { *; }
# LiteRT (распознавание еды): нативный код создаёт объекты Kotlin-обёртки по именам классов.
-keep class com.google.ai.edge.litert.** { *; }
-keep class org.tensorflow.lite.** { *; }
# ML Kit (штрихкоды, этикетки) создаёт свои компоненты по имени класса через конструктор без
# аргументов. Правило из самой библиотеки сохраняет класс, но не конструктор, и в «полном» режиме R8
# конструктор удалялся: распознавание не создавалось, и сканер сообщал «Камера не запустилась».
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); *; }
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_** { *; }
-keep class com.google.android.libraries.barhopper.** { *; }
-keep class com.google.barhopper.** { *; }
-keep class com.google.photos.vision.** { *; }
-keep class com.google.android.libraries.vision.** { *; }
# ONNX Runtime (чтение русского состава): нативный код создаёт OnnxTensor, TensorInfo, OrtException
# и другие объекты через JNI по имени и сигнатуре конструктора. В версии 2.3 правила не было: R8 вырезал
# эти конструкторы, и приложение падало при первом же чтении текста с фото.
-keep class ai.onnxruntime.** { *; }
# Flogger (логи MediaPipe) выбирает бэкенд по имени класса.
-keep class com.google.common.flogger.** { *; }

-dontwarn ai.onnxruntime.**
-dontwarn com.google.mediapipe.**
-dontwarn com.google.ai.edge.litert.**
-dontwarn org.tensorflow.lite.**
-dontwarn com.google.protobuf.**
-dontwarn com.google.auto.value.**
-dontwarn javax.annotation.**
-dontwarn com.google.errorprone.annotations.**
