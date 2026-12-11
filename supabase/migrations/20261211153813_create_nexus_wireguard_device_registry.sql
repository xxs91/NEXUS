-- Registry for the current authorized WireGuard device per NEXUS account.
-- The service role is the only role allowed to read or mutate this table.
create table if not exists public.nexus_wireguard_devices (
  user_id uuid primary key references auth.users(id) on delete cascade,
  device_id text not null,
  public_key text not null unique,
  assigned_ip inet not null unique,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create index if not exists nexus_wireguard_devices_device_id_idx
  on public.nexus_wireguard_devices (device_id);

alter table public.nexus_wireguard_devices enable row level security;

revoke all on table public.nexus_wireguard_devices from anon, authenticated;
grant all on table public.nexus_wireguard_devices to service_role;
