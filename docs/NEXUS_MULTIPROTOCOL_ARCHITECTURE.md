# NEXUS Multi-Protocol Architecture

Status: architecture baseline; no new protocol is advertised as connected until its Android engine, server and end-to-end tests pass.

## Goals
- Preserve the currently working WireGuard path as a rollback path.
- Add a single Android VPN service/core for proxy protocols where technically supported.
- Keep protocol selection separate from account/session authorization and server provisioning.
- Never put VPS control secrets, Supabase service-role credentials, or server private keys in the app.
- Do not silently downgrade to an unencrypted or direct route when a proxy fails.

## Protocol roadmap
| Protocol | Planned implementation | Notes |
|---|---|---|
| WireGuard | Existing native GoBackend, retained during migration | Existing profiles and peers must continue working. |
| AmneziaWG | Official AmneziaWG Android backend first; later evaluate sing-box compatibility | Do not assume standard sing-box builds support every AWG generation/obfuscation field. |
| VLESS + REALITY | sing-box core | Needs matching Xray-compatible server and per-user credentials. |
| Hysteria 2 | sing-box core | Requires UDP-capable server/network path and server credentials. |
| Shadowsocks | sing-box core | Use supported modern cipher/config formats. |
| Trojan | sing-box core | Requires TLS certificate/name configuration on server. |
| TUIC v5 | sing-box core | Requires QUIC/UDP server support. |

## Core decision
Use the official sing-box core as the first common engine for VLESS, Hysteria 2, Shadowsocks, Trojan and TUIC. Keep the existing WireGuard GoBackend operational during the migration. Integrate AmneziaWG with its official Android backend as a separate engine initially; do not silently substitute an unofficial fork or assume that a standard sing-box binary supports all AmneziaWG features.

Before selecting any fork or prebuilt binary, review its source, release provenance, license, build reproducibility, supported Android ABIs, update process and security posture. A third-party Flutter wrapper or fork is not automatically suitable for a native Capacitor/Java app.

## Android architecture
The Capacitor UI calls a stable native bridge. The bridge delegates to an engine adapter:
- WireGuardEngine: current implementation; remains the rollback path.
- SingBoxEngine: owns one sing-box process/config lifecycle and the Android VPN TUN.
- AmneziaEngine: official AWG backend, isolated until parity and lifecycle tests pass.

Only one engine may own Android's VPN interface at a time. Engine start/stop must be serialized. A failed start must leave the app in an explicit disconnected/error state; it must not claim a server handshake merely because the local TUN is up.

The engine adapter contract should expose prepare(config), connect(config), disconnect(), status(), and diagnostics(). Diagnostics may report a handshake only when the engine can actually verify it.

## Routing and leak protection
- Full-tunnel mode must account for both IPv4 and IPv6.
- Smart split routing must use maintained, versioned rule data and explicit DNS routing; do not implement it by adding a handful of guessed CIDR ranges to WireGuard AllowedIPs.
- DNS requests must follow the selected route. Avoid system-DNS fallback outside the tunnel.
- On tunnel loss, do not silently send traffic directly. Provide an explicit user-visible policy and test Android lockdown behavior.
- Per-app routing is a later Android-only enhancement; iOS has different Network Extension constraints.

## Backend model
The control plane should return a typed, short-lived, device-bound profile reference. The app should not receive the VPS control API secret or Supabase service-role key. Server credentials and client credentials are separate.

Each protocol needs its own server deployment, peer/user provisioning, revocation and health checks. Adding a client engine alone does not make the VPS support a protocol. The existing WireGuard interface and peers must not be deleted or modified as part of the initial client migration.

Ordinary-account single-device authorization remains enforced by the existing Supabase device-session flow. A protocol change does not create a second device session.

## Staged implementation and acceptance gates
1. Baseline: record current source/CI state; keep the existing signed WireGuard release reproducible.
2. Core build spike: pin an official sing-box release/commit; build Android native artifacts for supported ABIs in CI; record licenses and hashes. No production VPN path changes.
3. Isolated engine adapter: add a native adapter and configuration validation; verify connect/disconnect and VPN permission lifecycle in emulator.
4. Protocol server labs: test one protocol at a time against isolated test servers, starting with VLESS + REALITY, then Hysteria 2, Shadowsocks, Trojan and TUIC.
5. AmneziaWG: integrate official AWG Android source independently, verify supported AWG version and server compatibility; later evaluate whether a pinned common core can replace the separate adapter.
6. Routing: implement full-tunnel and smart-routing modes only after DNS/IPv4/IPv6 leak tests pass.
7. Production rollout: staged opt-in, server health/rollback, signed APK verification and real-device Wi-Fi/mobile-network tests.

No stage is complete until CI and the relevant runtime tests pass. No protocol should be shown as available in the production UI before its server provisioning and connection tests pass.

## Explicit non-goals
- No claim that any protocol is undetectable or unblockable.
- No removal of the current WireGuard engine during the migration.
- No export or reuse of the Android device private key for external clients.
- No secrets embedded in APK, web assets, source control or client configuration.

## Licensing and dependency gate

The official SagerNet/sing-box core is GPL-3.0. Before distributing an NEXUS APK that embeds libbox, resolve the app's licensing model: comply with GPL-3.0 for the combined distributed work (including corresponding source and notices) or obtain an appropriate separate commercial/licensing arrangement if available. Do not copy a prebuilt AAR from an unrelated fork simply to avoid this review. The initial CI spike may build and inspect the official libbox artifact without shipping it in a user-facing APK.

Official Android integration is through the gomobile-generated libbox AAR and the Android platform interface/VpnService lifecycle, not by launching a CLI binary with ProcessBuilder. Pin a specific upstream sing-box tag/commit, build reproducibly with recorded Go/JDK/Android SDK/NDK versions, and verify artifact hashes and ABI contents. Third-party wrappers are reference material only; review their license, provenance and source before adoption.

## Current integration findings

- NEXUS is a native Java + Capacitor Android project, not a Flutter app; Flutter plugins cannot be dropped in as-is.
- The current Android app already targets minSdk 24, compatible with the standard Android libbox target.
- The official core build process uses gomobile bindings and an Android AAR; the host app must implement the platform interface and own the Android VPN lifecycle.
- AmneziaWG remains a separate engine until compatibility is demonstrated against the exact upstream AWG implementation/version. Do not claim that standard sing-box automatically replaces the official AWG backend.
