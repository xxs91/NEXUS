# NEXUS Control API

Small loopback-only service used by the Supabase Edge Function to provision WireGuard peers.

## Runtime
- Listens only on 127.0.0.1:8080; Caddy terminates HTTPS.
- Requires NEXUS_CONTROL_SECRET (32+ characters).
- Uses wg and wg-quick to add/replace a peer on wg0 and persist wg0.conf.
- Reserves existing peers; dynamic addresses are allocated from 10.66.66.10-249.
- Persists account-to-peer mappings in /var/lib/nexus-control/peers.json (0600).
- Never receives or stores client private keys.

## API
POST /v1/peer/upsert
Authorization: Bearer <shared secret>
JSON: { "user_id": "<uuid>", "device_id": "<install id>", "public_key": "<WireGuard public key>" }

The caller must authenticate the user and verify the current device session before invoking this endpoint.
