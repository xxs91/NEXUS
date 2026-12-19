-- NEXUS subscription commerce foundation (schema only; no payment integration)
-- Safe to apply after reviewing in a Supabase staging project.
-- All writes to orders/subscriptions are reserved for trusted server-side code.
-- Never place the Supabase service_role key in the Android app or browser.

begin;

create table if not exists public.plans (
  id uuid primary key default gen_random_uuid(),
  code text not null unique check (code ~ '^[a-z0-9][a-z0-9_-]{1,63}$'),
  name text not null check (length(trim(name)) between 1 and 120),
  description text not null default '',
  price_minor bigint not null check (price_minor >= 0),
  currency char(3) not null check (currency ~ '^[A-Z]{3}$'),
  duration_days integer not null check (duration_days between 1 and 36500),
  is_active boolean not null default false,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.orders (
  id uuid primary key default gen_random_uuid(),
  order_no text not null unique,
  user_id uuid not null references auth.users(id) on delete restrict,
  plan_id uuid references public.plans(id) on delete restrict,
  plan_name_snapshot text not null,
  amount_minor bigint not null check (amount_minor >= 0),
  currency char(3) not null check (currency ~ '^[A-Z]{3}$'),
  status text not null default 'pending'
    check (status in ('pending','paid','cancelled','refunded','failed')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  check (length(trim(order_no)) between 1 and 80),
  check (length(trim(plan_name_snapshot)) between 1 and 120)
);

create index if not exists orders_user_created_idx
  on public.orders (user_id, created_at desc);

create table if not exists public.subscriptions (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete restrict,
  order_id uuid not null unique references public.orders(id) on delete restrict,
  status text not null default 'pending'
    check (status in ('pending','active','expired','cancelled')),
  starts_at timestamptz,
  ends_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  check (ends_at is null or starts_at is null or ends_at > starts_at)
);

create index if not exists subscriptions_user_status_idx
  on public.subscriptions (user_id, status);

create table if not exists public.admin_audit_logs (
  id bigint generated always as identity primary key,
  admin_user_id uuid references auth.users(id) on delete set null,
  action text not null check (length(trim(action)) between 1 and 100),
  target_type text not null check (length(trim(target_type)) between 1 and 80),
  target_id text,
  summary jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now()
);

alter table public.plans enable row level security;
alter table public.orders enable row level security;
alter table public.subscriptions enable row level security;
alter table public.admin_audit_logs enable row level security;

-- Public clients may read only active plan catalogue entries.
drop policy if exists "plans_read_active" on public.plans;
create policy "plans_read_active"
  on public.plans for select to anon, authenticated
  using (is_active = true);

-- Signed-in users may read only their own orders and subscriptions.
-- No client-side INSERT/UPDATE/DELETE policies are created intentionally.
drop policy if exists "orders_read_own" on public.orders;
create policy "orders_read_own"
  on public.orders for select to authenticated
  using (user_id = (select auth.uid()));

drop policy if exists "subscriptions_read_own" on public.subscriptions;
create policy "subscriptions_read_own"
  on public.subscriptions for select to authenticated
  using (user_id = (select auth.uid()));

-- Audit logs have no client policies: only trusted server-side administration
-- should write/read them after a separately reviewed authorization layer exists.

revoke all on public.plans, public.orders, public.subscriptions, public.admin_audit_logs
  from anon, authenticated;
grant select on public.plans to anon, authenticated;
grant select on public.orders, public.subscriptions to authenticated;

commit;
