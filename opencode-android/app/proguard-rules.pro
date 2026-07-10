# Release build currently runs with isMinifyEnabled = false.
# If minification is enabled later: commons-compress uses reflection for some codecs.
-keep class org.apache.commons.compress.** { *; }
