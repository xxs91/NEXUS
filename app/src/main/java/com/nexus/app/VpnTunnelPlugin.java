package com.nexus.app;

import android.app.Activity;
import android.content.Intent;
import android.net.VpnService;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import androidx.activity.result.ActivityResult;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;

import com.wireguard.android.backend.GoBackend;
import com.wireguard.android.backend.Tunnel;
import com.wireguard.config.Config;
import com.wireguard.crypto.Key;
import com.wireguard.crypto.KeyPair;
import com.wireguard.config.InetNetwork;
import com.wireguard.config.Peer;

import java.io.BufferedReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Native WireGuard tunnel bridge.
 *
 * The app must obtain a per-user WireGuard configuration from its authorized
 * control plane. No endpoint, key, or server credential is hard-coded here.
 */
@CapacitorPlugin(name = "NexusVpn")
public final class VpnTunnelPlugin extends Plugin {
    private static final String TUNNEL_NAME = "NEXUS";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile GoBackend backend;
    private volatile Tunnel tunnel;
    private volatile String state = "disconnected";

    @Override
    public void load() {
        super.load();
        backend = new GoBackend(getContext().getApplicationContext());
        tunnel = new Tunnel() {
            @Override
            public String getName() {
                return TUNNEL_NAME;
            }

            @Override
            public void onStateChange(State newState) {
                state = newState == State.UP ? "connected" : "disconnected";
            }
        };
    }


    private static final String KEYSTORE_ALIAS = "nexus_wg_private_key_aes_v1";

    @PluginMethod
    public void getOrCreatePublicKey(PluginCall call) {
        String accountId = call.getString("accountId");
        if (accountId == null || accountId.trim().length() < 16) {
            call.reject("缺少有效的账户标识。");
            return;
        }
        try {
            String prefName = "nexus_wireguard_keys";
            String prefKey = "account_" + sha256(accountId.trim());
            SharedPreferences prefs = getContext().getSharedPreferences(prefName, Activity.MODE_PRIVATE);
            String encrypted = prefs.getString(prefKey, null);
            KeyPair pair;
            if (encrypted == null) {
                pair = new KeyPair();
                String sealed = encryptPrivateKey(pair.getPrivateKey().toBase64());
                if (!prefs.edit().putString(prefKey, sealed).commit()) {
                    call.reject("无法安全保存设备密钥。");
                    return;
                }
            } else {
                pair = new KeyPair(Key.fromBase64(decryptPrivateKey(encrypted)));
            }
            JSObject result = new JSObject();
            result.put("publicKey", pair.getPublicKey().toBase64());
            call.resolve(result);
        } catch (Exception error) {
            call.reject("设备密钥生成或安全存储失败：" + safeMessage(error));
        }
    }

    @PluginMethod
    public void connectProvisioned(PluginCall call) {
        String accountId = call.getString("accountId");
        String endpoint = call.getString("endpoint");
        String serverPublicKey = call.getString("serverPublicKey");
        String assignedAddress = call.getString("assignedAddress");
        String dns = call.getString("dns", "1.1.1.1");
        if (accountId == null || endpoint == null || serverPublicKey == null || assignedAddress == null) {
            call.reject("服务器下发的连接参数不完整。");
            return;
        }
        try {
            String prefKey = "account_" + sha256(accountId.trim());
            SharedPreferences prefs = getContext().getSharedPreferences("nexus_wireguard_keys", Activity.MODE_PRIVATE);
            String encrypted = prefs.getString(prefKey, null);
            if (encrypted == null) throw new IllegalStateException("本机尚未生成 WireGuard 密钥，请重新获取配置。");
            String privateKey = decryptPrivateKey(encrypted);
            String rawConfig = "[Interface]\\n"
                    + "PrivateKey = " + privateKey + "\\n"
                    + "Address = " + assignedAddress + "\\n"
                    + "DNS = " + dns + "\\n\\n"
                    + "[Peer]\\n"
                    + "PublicKey = " + serverPublicKey + "\\n"
                    + "AllowedIPs = 0.0.0.0/0, ::/0\\n"
                    + "Endpoint = " + endpoint + "\\n"
                    + "PersistentKeepalive = 25\\n";
            call.getData().put("config", rawConfig);
            final Config parsed = Config.parse(new BufferedReader(new StringReader(withIpv6BlockRoute(rawConfig))));
            validateFullTunnel(parsed);
            Intent permissionIntent = VpnService.prepare(getContext());
            if (permissionIntent != null) {
                startActivityForResult(call, permissionIntent, "vpnPermissionResult");
                return;
            }
            startTunnel(call, parsed);
        } catch (Exception error) {
            call.reject("自动配置或连接失败：" + safeMessage(error));
        }
    }

    private String sha256(String value) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(digest, Base64.NO_WRAP | Base64.URL_SAFE);
    }

    private SecretKey getOrCreateEncryptionKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        if (keyStore.containsAlias(KEYSTORE_ALIAS)) {
            return ((SecretKey) keyStore.getKey(KEYSTORE_ALIAS, null));
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build());
        return generator.generateKey();
    }

    private String encryptPrivateKey(String privateKey) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateEncryptionKey());
        byte[] iv = cipher.getIV();
        byte[] encrypted = cipher.doFinal(privateKey.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(iv, Base64.NO_WRAP) + ":"
                + Base64.encodeToString(encrypted, Base64.NO_WRAP);
    }

    private String decryptPrivateKey(String sealed) throws Exception {
        String[] parts = sealed.split(":", 2);
        if (parts.length != 2) throw new IllegalArgumentException("密钥存储格式无效。");
        byte[] iv = Base64.decode(parts[0], Base64.NO_WRAP);
        byte[] encrypted = Base64.decode(parts[1], Base64.NO_WRAP);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateEncryptionKey(), new GCMParameterSpec(128, iv));
        return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
    }

    @PluginMethod
    public void connect(PluginCall call) {
        String rawConfig = call.getString("config");
        if (rawConfig == null || rawConfig.trim().isEmpty()) {
            call.reject("缺少服务器下发的 WireGuard 配置。");
            return;
        }

        final Config parsed;
        try {
            parsed = Config.parse(new BufferedReader(new StringReader(withIpv6BlockRoute(rawConfig))));
            validateFullTunnel(parsed);
        } catch (Exception error) {
            call.reject("WireGuard 配置无效或未满足全隧道安全要求：" + safeMessage(error));
            return;
        }

        Intent permissionIntent = VpnService.prepare(getContext());
        if (permissionIntent != null) {
            startActivityForResult(call, permissionIntent, "vpnPermissionResult");
            return;
        }
        startTunnel(call, parsed);
    }

    @ActivityCallback
    private void vpnPermissionResult(PluginCall call, ActivityResult result) {
        if (call == null) return;
        if (result.getResultCode() != Activity.RESULT_OK) {
            call.reject("用户未授权 Android VPN 连接。");
            return;
        }
        String rawConfig = call.getString("config");
        try {
            Config parsed = Config.parse(new BufferedReader(new StringReader(withIpv6BlockRoute(rawConfig))));
            validateFullTunnel(parsed);
            startTunnel(call, parsed);
        } catch (Exception error) {
            call.reject("WireGuard 配置无效：" + safeMessage(error));
        }
    }


    /**
     * The current Hong Kong VPS is IPv4-only. Route IPv6 into the WireGuard
     * interface as well; the server has no IPv6 forwarding, so IPv6 is dropped
     * rather than escaping directly over the device's physical network.
     */
    private String withIpv6BlockRoute(String rawConfig) {
        String[] lines = rawConfig.split("\\r?\\n", -1);
        boolean inPeer = false;
        boolean foundAllowedIps = false;
        StringBuilder output = new StringBuilder();
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("[") && trimmed.endsWith("]")) inPeer = "[Peer]".equalsIgnoreCase(trimmed);
            if (inPeer && trimmed.regionMatches(true, 0, "AllowedIPs", 0, 10)
                    && trimmed.contains("=")) {
                String[] pair = trimmed.split("=", 2);
                String routes = pair[1].trim();
                boolean hasIpv6Default = false;
                for (String route : routes.split(",")) {
                    if ("::/0".equals(route.trim())) hasIpv6Default = true;
                }
                if (!hasIpv6Default) line = pair[0] + "= " + routes + ", ::/0";
                foundAllowedIps = true;
            }
            output.append(line).append('\n');
        }
        if (!foundAllowedIps) throw new IllegalArgumentException("配置缺少 Peer AllowedIPs。");
        return output.toString();
    }

    private void validateFullTunnel(Config config) throws Exception {
        if (config.getPeers().size() != 1) {
            throw new IllegalArgumentException("当前版本要求每条隧道使用一个服务器 Peer，以启用系统级全隧道保护。");
        }
        if (config.getInterface().getDnsServers().isEmpty()) {
            throw new IllegalArgumentException("配置必须包含 DNS 服务器。");
        }
        boolean ipv4Default = false;
        boolean ipv6Default = false;
        for (Peer peer : config.getPeers()) {
            for (InetNetwork route : peer.getAllowedIps()) {
                InetAddress address = route.getAddress();
                if (route.getMask() == 0 && address instanceof Inet4Address) ipv4Default = true;
                if (route.getMask() == 0 && address instanceof Inet6Address) ipv6Default = true;
            }
        }
        if (!ipv4Default || !ipv6Default) {
            throw new IllegalArgumentException("AllowedIPs 必须同时包含 0.0.0.0/0 和 ::/0，避免 IPv4/IPv6 流量绕过隧道。");
        }
    }

    private void startTunnel(PluginCall call, Config config) {
        worker.execute(() -> {
            try {
                backend.setState(tunnel, Tunnel.State.UP, config);
                JSObject result = new JSObject();
                result.put("state", state);
                result.put("engine", backend.getVersion());
                result.put("protocol", "wireguard");
                call.resolve(result);
            } catch (Exception error) {
                state = "disconnected";
                call.reject("WireGuard 连接失败：" + safeMessage(error));
            }
        });
    }

    @PluginMethod
    public void disconnect(PluginCall call) {
        worker.execute(() -> {
            try {
                backend.setState(tunnel, Tunnel.State.DOWN, null);
                state = "disconnected";
                JSObject result = new JSObject();
                result.put("state", state);
                call.resolve(result);
            } catch (Exception error) {
                call.reject("断开 VPN 失败：" + safeMessage(error));
            }
        });
    }

    @PluginMethod
    public void getStatus(PluginCall call) {
        JSObject result = new JSObject();
        result.put("state", state);
        result.put("protocol", "wireguard");
        result.put("engine", backend == null ? "unavailable" : backend.getVersion());
        call.resolve(result);
    }

    private String safeMessage(Exception error) {
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) return error.getClass().getSimpleName();
        return message.length() > 240 ? message.substring(0, 240) : message;
    }
}
