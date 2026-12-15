# Project-specific R8 rules can be added here.

# Shizuku loads the User Service by class name from its Binder-side process.
-keep class com.droidconvert.core.ShizukuFileAccessUserService { public <init>(); *; }
-keep class com.droidconvert.core.IFileAccessService$Stub { *; }

# ARSCLib uses reflective binary block factories and APK archive adapters.
-keep class com.reandroid.** { *; }
# apksig performs provider/algorithm dispatch while signing and verifying rebuilt APKs.
-keep class com.android.apksig.** { *; }

# Bundletool APK-set targeting uses generated protobuf models and service-loaded helpers.
-keep class com.android.tools.build.bundletool.** { *; }
-keep class com.android.bundle.** { *; }
-keep class com.google.protobuf.** { *; }
