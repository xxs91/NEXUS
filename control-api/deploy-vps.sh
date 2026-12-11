#!/usr/bin/env bash
set -euo pipefail

DOMAIN="nexus-control.duckdns.org"
REPO_RAW="https://raw.githubusercontent.com/xxs91/NEXUS/5039d222738a1f422b972c869168f4909960893a/control-api"

if [[ $EUID -ne 0 ]]; then echo "请使用 root 执行"; exit 1; fi
if ! command -v wg >/dev/null || ! systemctl is-active --quiet wg-quick@wg0; then
  echo "WireGuard wg0 未运行；为保护现有节点，部署已停止。"; exit 1
fi
if ! command -v caddy >/dev/null; then echo "未检测到 Caddy，部署停止。"; exit 1; fi
if [[ ! -s /etc/wireguard/server_public.key || ! -s /etc/wireguard/wg0.conf ]]; then
  echo "WireGuard 配置或服务器公钥缺失，部署停止。"; exit 1
fi

apt-get update -y
apt-get install -y golang-go curl openssl
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
curl -fsSL "$REPO_RAW/go.mod" -o "$TMP/go.mod"
curl -fsSL "$REPO_RAW/main.go" -o "$TMP/main.go"
(cd "$TMP" && go build -trimpath -ldflags="-s -w" -o nexus-control-api .)
install -m 0755 "$TMP/nexus-control-api" /usr/local/bin/nexus-control-api

install -d -m 0700 /var/lib/nexus-control
if [[ ! -f /etc/nexus-control.env ]]; then
  SECRET="$(openssl rand -hex 32)"
  cat > /etc/nexus-control.env <<EOF
NEXUS_CONTROL_SECRET=$SECRET
WG_INTERFACE=wg0
WG_ENDPOINT=47.238.166.225:51820
WG_SERVER_PUBLIC_KEY_FILE=/etc/wireguard/server_public.key
NEXUS_STATE_PATH=/var/lib/nexus-control/peers.json
EOF
  chmod 0600 /etc/nexus-control.env
else
  SECRET="$(sed -n 's/^NEXUS_CONTROL_SECRET=//p' /etc/nexus-control.env | head -n1)"
  if [[ ${#SECRET} -lt 32 ]]; then echo "现有控制密钥格式不正确，停止以避免覆盖。"; exit 1; fi
fi

curl -fsSL "$REPO_RAW/nexus-control.service" -o /etc/systemd/system/nexus-control.service
chmod 0644 /etc/systemd/system/nexus-control.service
systemctl daemon-reload
systemctl enable --now nexus-control.service

cp -a /etc/caddy/Caddyfile "/etc/caddy/Caddyfile.backup.$(date +%Y%m%d%H%M%S)"
cat > /etc/caddy/Caddyfile <<EOF
$DOMAIN {
    encode zstd gzip
    reverse_proxy 127.0.0.1:8080
}
EOF
caddy fmt --overwrite /etc/caddy/Caddyfile
caddy validate --config /etc/caddy/Caddyfile
systemctl reload caddy

echo
echo "=== NEXUS 控制服务部署完成 ==="
echo "本机健康检查："
curl -fsS http://127.0.0.1:8080/health
echo
echo "Supabase Edge Function 需要配置以下两个 Secrets："
echo "NEXUS_CONTROL_URL=https://$DOMAIN"
echo "NEXUS_CONTROL_SECRET=$SECRET"
echo
echo "请只将上面两项填入 Supabase Dashboard > Edge Functions > Secrets。"
echo "不要把密钥发到聊天、GitHub 或 APK。"
