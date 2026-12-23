# Keep Rust JNI bridge and native entry points
-keep class dev.ark.proof.ArkBridge {
    *;
}
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Keep Android entry points
-keep class dev.ark.proof.MainActivity { *; }
-keep class dev.ark.proof.ArkPlaybackService { *; }
-keep class dev.ark.proof.ArkDownloadService { *; }
-keep class dev.ark.proof.TrackItem { *; }
