# Tree Survey App — Proguard Rules
# Keep TFLite classes
-keep class org.tensorflow.** { *; }
-keep class com.google.flatbuffers.** { *; }

# Keep OkHttp/WebSocket
-keep class okhttp3.** { *; }
-keep class okio.** { *; }

# Keep Room entities
-keep class com.treesurvey.app.data.db.** { *; }
