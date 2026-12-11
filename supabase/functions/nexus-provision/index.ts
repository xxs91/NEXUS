import { createClient } from "npm:@supabase/supabase-js@2";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);

  const authHeader = req.headers.get("Authorization") ?? "";
  const token = authHeader.startsWith("Bearer ") ? authHeader.slice(7) : "";
  if (!token) return json({ error: "missing_bearer_token" }, 401);

  const supabaseUrl = Deno.env.get("SUPABASE_URL");
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY");
  const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  const controlUrl = Deno.env.get("NEXUS_CONTROL_URL");
  const controlSecret = Deno.env.get("NEXUS_CONTROL_SECRET");
  if (!supabaseUrl || !anonKey || !serviceRoleKey || !controlUrl || !controlSecret) {
    return json({ error: "control_plane_not_configured" }, 503);
  }
  if (!controlUrl.startsWith("https://")) return json({ error: "control_url_must_use_https" }, 503);

  const authClient = createClient(supabaseUrl, anonKey, {
    auth: { persistSession: false, autoRefreshToken: false },
  });
  const { data: authData, error: authError } = await authClient.auth.getUser(token);
  if (authError || !authData.user) return json({ error: "invalid_session" }, 401);

  let body: { deviceId?: unknown; publicKey?: unknown };
  try { body = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  const deviceId = typeof body.deviceId === "string" ? body.deviceId.trim() : "";
  const publicKey = typeof body.publicKey === "string" ? body.publicKey.trim() : "";
  if (deviceId.length < 16 || deviceId.length > 100) return json({ error: "invalid_device_id" }, 400);
  try {
    const raw = Uint8Array.from(atob(publicKey), (c) => c.charCodeAt(0));
    if (raw.length !== 32 || btoa(String.fromCharCode(...raw)) !== publicKey) throw new Error("bad key");
  } catch {
    return json({ error: "invalid_wireguard_public_key" }, 400);
  }

  const admin = createClient(supabaseUrl, serviceRoleKey, {
    auth: { persistSession: false, autoRefreshToken: false },
  });
  const { data: session, error: sessionError } = await admin
    .from("nexus_device_sessions")
    .select("device_id")
    .eq("user_id", authData.user.id)
    .maybeSingle();
  if (sessionError) return json({ error: "device_session_lookup_failed" }, 500);
  if (!session || session.device_id !== deviceId) return json({ error: "device_session_not_current" }, 403);

  const { data: profile, error: profileError } = await admin
    .from("profiles")
    .select("account_status")
    .eq("id", authData.user.id)
    .maybeSingle();
  if (profileError) return json({ error: "account_status_lookup_failed" }, 500);
  if (profile?.account_status && profile.account_status !== "active") {
    return json({ error: "account_not_active" }, 403);
  }

  let upstream: Response;
  try {
    upstream = await fetch(new URL("/v1/peer/upsert", controlUrl), {
      method: "POST",
      headers: {
        "Authorization": `Bearer ${controlSecret}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ user_id: authData.user.id, device_id: deviceId, public_key: publicKey }),
      signal: AbortSignal.timeout(15000),
    });
  } catch {
    return json({ error: "nexus_control_unreachable" }, 502);
  }
  const payload = await upstream.json().catch(() => ({}));
  if (!upstream.ok) {
    console.error("NEXUS control API rejected provisioning", upstream.status, payload?.error);
    return json({ error: "provisioning_failed", detail: payload?.error ?? "upstream_error" }, 502);
  }
  if (typeof payload.assigned_address !== "string" ||
      typeof payload.endpoint !== "string" ||
      typeof payload.server_public_key !== "string") {
    return json({ error: "invalid_control_response" }, 502);
  }
  const { error: registryError } = await admin.from("nexus_wireguard_devices").upsert({
    user_id: authData.user.id,
    device_id: deviceId,
    public_key: publicKey,
    assigned_ip: payload.assigned_address.split("/")[0],
    updated_at: new Date().toISOString(),
  }, { onConflict: "user_id" });
  if (registryError) {
    console.error("NEXUS device registry write failed", registryError.message);
    return json({ error: "device_registry_write_failed" }, 500);
  }
  return json({
    endpoint: payload.endpoint,
    serverPublicKey: payload.server_public_key,
    assignedAddress: payload.assigned_address,
    dns: payload.dns ?? "1.1.1.1",
    allowedIps: "0.0.0.0/0, ::/0",
    persistentKeepalive: 25,
  });
});
