# Implementation status

| Feature | Status |
|---|---|
| Android installed-package inventory | Source implemented; device validation pending |
| Package name, label, version, APK paths and source size | Source implemented |
| Base/split identification | Source implemented |
| SAF APK byte export and SHA-256 receipt | Source implemented; SAF UI wiring pending |
| APKS-style archive assembly | Streaming ZIP container builder and unit tests added; Android UI wiring pending |
| APK structural/signature verification | Not implemented |
| Compatibility analyzer primitives | Source implemented; unit tests included |
| User-selected document export | SAF integration pending |
| Windows ADB install bridge | .NET 8 CLI source implemented; Windows CI/device validation pending |
| Runtime wrapper / emulator configuration UI | Not implemented |
| Native Windows porting | Not implemented; requires source/app-specific rewrite |
| End-to-end, performance and device testing | Pending; CI workflow has been added and is running |

This status is intentionally conservative. A source implementation is not considered production-ready until the corresponding build, unit, integration, and device tests pass. Update this table only with test evidence and commit references.
