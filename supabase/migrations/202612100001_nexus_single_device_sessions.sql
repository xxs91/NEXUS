-- NEXUS single-device account sessions
-- One authenticated account may have exactly one active device session.
-- A successful claim replaces the previous device session; the previous client
-- detects the replacement through nexus_check_device_session() and signs out.
create table if not exists public.nexus_device_sessions (
  user_id uuid primary key references auth.users(id) on delete cascade,
  device_id text not null,
  device_label text not null default 'Android device',
  session_generation bigint not null default 1,
  claimed_at timestamptz not null default now(),
  last_seen_at timestamptz not null default now()
);

alter table public.nexus_device_sessions enable row level security;

-- No direct table access from client roles. All access goes through the
-- narrowly-scoped SECURITY DEFINER RPCs below.
revoke all on public.nexus_device_sessions from anon, authenticated;

create or replace function public.nexus_claim_device_session(
  p_device_id text,
  p_device_label text default 'Android device'
)
returns table (
  accepted boolean,
  replaced_previous_device boolean,
  session_generation bigint
)
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_user_id uuid := auth.uid();
  v_previous_device text;
  v_generation bigint;
begin
  if v_user_id is null then
    raise exception 'Authentication required';
  end if;
  if p_device_id is null or length(trim(p_device_id)) < 16 or length(p_device_id) > 128 then
    raise exception 'Invalid device identifier';
  end if;

  -- Serialize simultaneous first-time claims for the same account.
  perform pg_advisory_xact_lock(hashtextextended(v_user_id::text, 0));

  select s.device_id, s.session_generation
    into v_previous_device, v_generation
    from public.nexus_device_sessions s
   where s.user_id = v_user_id
   for update;

  if not found then
    insert into public.nexus_device_sessions(user_id, device_id, device_label)
    values (v_user_id, p_device_id, left(coalesce(nullif(trim(p_device_label), ''), 'Android device'), 80))
    returning session_generation into v_generation;
    return query select true, false, v_generation;
    return;
  end if;

  if v_previous_device = p_device_id then
    update public.nexus_device_sessions
       set device_label = left(coalesce(nullif(trim(p_device_label), ''), 'Android device'), 80),
           last_seen_at = now()
     where user_id = v_user_id;
    return query select true, false, v_generation;
    return;
  end if;

  update public.nexus_device_sessions
     set device_id = p_device_id,
         device_label = left(coalesce(nullif(trim(p_device_label), ''), 'Android device'), 80),
         session_generation = session_generation + 1,
         claimed_at = now(),
         last_seen_at = now()
   where user_id = v_user_id
   returning public.nexus_device_sessions.session_generation into v_generation;

  return query select true, true, v_generation;
end;
$$;

create or replace function public.nexus_check_device_session(p_device_id text)
returns boolean
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_user_id uuid := auth.uid();
  v_matches boolean := false;
begin
  if v_user_id is null then
    return false;
  end if;
  update public.nexus_device_sessions
     set last_seen_at = now()
   where user_id = v_user_id
     and device_id = p_device_id
  returning true into v_matches;
  return coalesce(v_matches, false);
end;
$$;

revoke all on function public.nexus_claim_device_session(text, text) from public, anon;
revoke all on function public.nexus_check_device_session(text) from public, anon;
grant execute on function public.nexus_claim_device_session(text, text) to authenticated;
grant execute on function public.nexus_check_device_session(text) to authenticated;
