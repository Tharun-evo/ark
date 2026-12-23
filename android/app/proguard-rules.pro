# Keep all app classes, models, services, and Rust JNI bridge intact under R8
-keep class dev.ark.proof.** { *; }
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
