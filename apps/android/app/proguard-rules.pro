# Keep JNI callback class and constructor referenced from Rust (crates/android-ffi).
-keep class com.morfpix.app.ConvertResponse {
    public <init>(byte[], java.lang.String, java.lang.String);
    *;
}
-keep class com.morfpix.app.MorfpixNative {
    *;
}
