# NEXUS sing-box status audit

Audit baseline: `temp/singbox-1.14.8-pin` at commit
`de0216a9f43a06d8ba91088094ec108dfee3bd2c`.

This document records repository facts only. It is not a claim that sing-box is
a production-ready connection engine.

## Confirmed in source

- `app/build.gradle` references `app/libs/libbox-universal.aar`.
- The AAR is supplied as a CI artifact; it is not committed to this repository.
- `app/src/main/AndroidManifest.xml` declares
  `com.nexus.app.SingBoxVpnService` as a non-exported Android VPN service.
- `app/src/main/java/com/nexus/app/SingBoxVpnService.java` contains a TUN
  establishment helper, address/route/package handling, and revoke/destroy
  cleanup methods.
- The service's `onStartCommand` currently returns
  `START_NOT_STICKY`; the class does not itself demonstrate a complete
  foreground-service lifecycle.
- The current service source does not establish that the generated libbox
  `PlatformInterface` and `CommandServer` are wired to a running engine.
- `VpnTunnelPlugin.java` still contains the existing WireGuard GoBackend
  bridge. It must remain the known-good rollback path.

## Confirmed CI scope

Workflow: `.github/workflows/singbox-libbox-validation.yml`.

- Builds the upstream sing-box source at the pinned commit
  `b5576563db0e9cd475f2140d40c269e99dab0085`.
- Builds native artifacts for arm64, arm, amd64, and 386.
- Packages a universal AAR and checks the four expected JNI library paths.
- Downloads the AAR into the Android build and compiles a Debug APK.
- The workflow's successful Android build proves compile-time integration only.
  It does not prove a live tunnel, server handshake, DNS correctness, traffic
  routing, process recovery, or coexistence with the WireGuard backend.

## Build supply-chain gaps

- The workflow uses a mixture of commit-pinned and moving action references.
- The NDK setup action is referenced by a moving major tag.
- Several Android build actions are referenced by moving major tags.
- The web dependency install uses `npm install`; no package lockfile was
  present in the audited tree, so dependency resolution is not fully frozen.
- The repository tree did not contain a Gradle wrapper at this audit baseline.

These are reproducibility and provenance gaps, not evidence of a runtime defect.

## Release gate

Do not call sing-box production-ready or publish it as an available protocol
until the project has completed the appropriate legal/license review, source
and dependency provenance review, supported-device testing, lifecycle and
failure testing, and end-to-end validation. A Debug APK is not a signed
production release and must not be used to replace the user's installed app.

## Scope of this audit

This audit deliberately does not implement protocol camouflage, detection
evasion, server deployment, or traffic-routing bypass behavior. Existing
WireGuard source and production configuration are left unchanged.
