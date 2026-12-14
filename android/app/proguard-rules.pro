# Project-specific R8 rules can be added here.

# Shizuku loads the User Service by class name from its Binder-side process.
-keep class com.droidconvert.core.ShizukuFileAccessUserService { public <init>(); *; }
-keep class com.droidconvert.core.IFileAccessService$Stub { *; }
