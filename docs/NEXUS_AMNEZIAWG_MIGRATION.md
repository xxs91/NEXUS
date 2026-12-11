# NEXUS AmneziaWG 流量混淆改造方案

> 状态：设计与兼容性验证阶段。当前生产连接保持普通 WireGuard，不在本阶段修改现有 wg0、51820/UDP 或现有 Peer。

## 目标

在保留 WireGuard 的 Noise_IK、Curve25519 与 ChaCha20-Poly1305 加密核心的前提下，为 NEXUS 增加可选的 AmneziaWG 传输混淆能力。混淆用于改变隧道外部可观察到的协议特征，不等于增强载荷加密，也不保证在所有网络中都能连接。

## 当前仓库基线

- Android 原生隧道桥：`app/src/main/java/com/nexus/app/VpnTunnelPlugin.java`
- 当前 Android 引擎依赖：`com.wireguard.android:tunnel:1.0.20250531`
- 当前连接：`GoBackend`，普通 WireGuard，单 Peer，全隧道 IPv4/IPv6 路由。
- 服务端：`control-api/main.go` 管理现有 WireGuard Peer；生产接口为现有 wg0。
- 当前版本：Android 1.0.29 / versionCode 30。
- 设备私钥由 Android Keystore 的 AES-GCM 密钥保护，服务端仅应接收公钥。

## 技术判断

AmneziaWG 不是普通 WireGuard 配置的一个开关。客户端与服务端必须使用兼容的 AmneziaWG 实现及匹配的配置参数。现有 WireGuard Android Maven 依赖不能直接提供 AmneziaWG 混淆能力。

官方 Android 客户端仓库包含独立的 tunnel 模块、JNI/CMake 与 Go 实现；上游目前没有可直接依赖的官方 Maven Central 成品。因此集成需要评估以源码/子模块方式构建原生隧道库，不能只修改 Java 配置字符串。

## 分阶段实施

### 阶段 A：隔离式兼容性验证（不影响现有用户）

1. 固定并审查 AmneziaWG 上游 Android tunnel 模块及其 Go 子模块版本、许可证、构建链和 ABI。
2. 确认当前 Capacitor/Gradle/JDK/NDK 环境可构建该模块。
3. 在独立测试目标中验证 AmneziaWG Android 引擎能启动、停止、报告状态；不替换现有 WireGuard 引擎。
4. 服务端只规划独立测试接口/端口和独立接口，不触碰生产 wg0、51820/UDP、现有 Peer 或 NAT 规则。
5. 完成 Android 与服务端版本/参数互通测试后，才进入下一阶段。

### 阶段 B：双引擎并存

1. 保留现有 WireGuard 引擎作为默认/回退路径。
2. 新增 AmneziaWG 引擎，使用独立 UDP 端口、独立服务端接口和独立 Peer 状态文件。
3. 由受认证的 provisioning API 返回协议类型、端点、公钥、地址、DNS 与必要的 AWG 参数；绝不返回 Control API Secret 或服务器管理凭证。
4. 设备私钥仍在本机生成和保存；不同设备使用独立密钥。
5. 不允许客户端提交任意服务端配置参数来执行服务器管理操作。

### 阶段 C：灰度与回退

1. 先由开发者测试设备启用，不自动迁移普通用户。
2. 验证 Wi-Fi/移动网络切换、休眠唤醒、IPv4/IPv6、DNS、MTU、握手恢复、卸载升级和签名覆盖安装。
3. 记录握手时间、丢包、吞吐、耗电和失败原因；不得把本地隧道 UP 当成服务端握手成功。
4. AmneziaWG 不可用时允许用户/策略回退普通 WireGuard。
5. 通过测试后再决定是否将其设为默认连接方式。

## 安全与运维约束

- 不复用或导出当前 Android 设备私钥给第三方客户端。
- 不将 NEXUS Control API Secret、Supabase service-role key、VPS SSH 私钥写入 APK、配置文件、日志或客户端响应。
- 旧 WireGuard 节点必须持续可用，直到新协议完成真实设备验证。
- 服务端安装/升级必须可回滚；任何变更前备份 WireGuard 配置、Peer 状态和 systemd 配置。
- 混淆不等于匿名，也不保证不可检测、不可封锁或绕过所有网络策略。

## 验收标准

- 普通 WireGuard 连接和现有用户配置不受影响。
- AmneziaWG Android 客户端与服务端完成真实握手及双向数据传输。
- 设备密钥隔离、撤销、重启持久化和回滚验证通过。
- 手机在 Wi-Fi 与移动网络切换后能恢复连接，且 DNS/IPv6 不发生隧道外泄。
- CI 能构建可覆盖安装的 APK，并验证签名与版本号。
