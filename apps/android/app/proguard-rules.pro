# Keep JNI callback class and constructor referenced from Rust (crates/android-ffi).
-keep class com.morfpix.app.ConvertResponse {
    public <init>(byte[], java.lang.String, java.lang.String);
    *;
}
-keep class com.morfpix.app.MorfpixNative {
    *;
}

# Room & WorkManager under R8 full mode (room-runtime 2.6.1 omits <init>() from its consumer rule).
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep class androidx.work.impl.WorkDatabase_Impl {
    <init>();
}
-keep class com.morfpix.app.BatchConversionWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class androidx.work.impl.foreground.SystemForegroundService {
    <init>();
}
-keep class androidx.work.impl.background.systemjob.SystemJobService {
    <init>();
}
