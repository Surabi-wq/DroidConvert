# Test strategy

Functional tests cover package classification, metadata, hashing, archive generation, and analyzer outcomes. Integration tests cover PackageManager and SAF on real Android API levels and emulator/ADB launch on Windows. Compatibility cases include single APK, base plus configuration splits, ABI mismatch, minSdk mismatch, missing Play Services, absent hardware features, and incomplete evidence. Failure tests include denied permissions, revoked URI grants, unreadable files, malformed ZIPs, duplicate paths, disk-full conditions, missing runtime executables, and process timeouts. Performance tests verify streaming behavior and bounded memory on large APKs. Regression tests retain fixture hashes.

Initial repository creation had no attached Android device or Windows runtime. Device and Windows integration testing remains pending; source creation is not evidence of a passing build.
