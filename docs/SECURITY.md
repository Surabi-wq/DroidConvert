# Security boundaries

- No root access, sandbox escape, private-data scraping, signature bypass, DRM circumvention, or license circumvention.
- Installed packages are accessed through PackageManager and Android package-visibility policy.
- APK export copies original bytes and does not patch manifests or inject code.
- User files are selected through system document pickers and accessed only through granted content URIs.
- Archive processing must defend against path traversal, duplicate names, malformed ZIP metadata, and oversized entries. Never execute archive contents.
- External runtime launch is opt-in and uses an explicit executable path with argument-list APIs.
- Logs must not contain file contents, credentials, or sensitive URI tokens.
