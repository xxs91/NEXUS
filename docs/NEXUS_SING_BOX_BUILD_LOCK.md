# NEXUS sing-box Android build lock

Status: initial reproducible-build baseline; this file does not mean libbox has been built or integrated.

## Core source

- Upstream: https://github.com/SagerNet/sing-box
- Release tag: `v1.14.8`
- Upstream release commit prefix: `b5576563db0e9cd475f2140d40c269e99dab0085` (verified from the upstream GitHub tag)
- Channel: stable release; do not use `1.15.0-alpha.*` for the first NEXUS integration.
- License: GPL-3.0; include the corresponding license and source-offer/source distribution obligations with any distribution.

## Android binding

- Binding target: upstream `experimental/libbox` via `gomobile bind`.
- Java package: `io.nekohasekai`.
- Android API target: 24 (matches NEXUS minSdk 24).
- Artifact name: `libbox.aar`.
- Integration contract: use the upstream Android `PlatformInterface` / `VpnService` lifecycle; do not launch the CLI with `ProcessBuilder`.

## Build policy

- Build from the upstream immutable tag, then record the resolved full Git commit SHA and SHA-256 of the resulting AAR.
- Go toolchain: `1.26.11` (upstream v1.14.8 Android CI pin; satisfies `go 1.26.0` in `go.mod`).
- JDK: Eclipse Temurin `17` (upstream Android library build requirement).
- Android NDK: `28.0.13004108` / r28 (the exact NDK version hard-coded by upstream `cmd/internal/build_shared/sdk.go`).
- gomobile/gobind: `github.com/sagernet/gomobile` `v0.1.13` (upstream `make lib_install` target).
- Pin Go, gomobile, Android SDK, NDK, JDK, and GitHub Actions by exact versions/commit SHAs in the build workflow before relying on CI output.
- Do not use a third-party prebuilt AAR as a substitute for the upstream source build.
- Build the AAR in isolation first. Do not change the production Android dependency graph, existing WireGuard backend, VPS configuration, or release workflow until the isolated artifact passes validation.
- Initial ABI validation must cover the NEXUS-supported Android ABIs; do not silently omit an ABI.
- Keep this work on the temporary branch `temp/singbox-1.14.8-pin`; merge only after reproducible build and integration tests pass, then delete the temporary branch.

## Validation gates

1. Resolve and record the full upstream commit for `v1.14.8`.
2. Freeze the exact Go/gomobile/JDK/SDK/NDK versions and action SHAs.
3. Build `libbox.aar` from source.
4. Inspect AAR contents, Android manifest/minSdk, Java API surface, native ABIs, and checksums.
5. Compile a minimal Android binding smoke test without replacing the current WireGuard implementation.
6. Only then plan the NEXUS engine adapter and protocol configuration layer.

## Important

This is a source/build pin only. It does not enable any new protocol in NEXUS, does not alter server provisioning, and does not produce an installable APK.
