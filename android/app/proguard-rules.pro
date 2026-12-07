# Library data is (de)serialized with kotlinx-serialization (rules ship with the library).
# Keep the app's own classes readable in crash logs.
-keepattributes SourceFile,LineNumberTable

# Google Cast creates the options provider by name (manifest meta-data).
-keep class com.animeorbit.app.cast.CastOptionsProvider { <init>(); }
