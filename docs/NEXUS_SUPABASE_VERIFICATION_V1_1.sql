-- NEXUS V1.1 Supabase verification queries
-- READ-ONLY: this file does not create, alter, insert, update, or delete anything.
-- Run in Supabase SQL Editor after applying the commerce migration.
-- Review the result sets; do not treat an empty table as a failed schema check.

-- 1) Confirm the four commerce tables and their columns.
select table_name, column_name, data_type, is_nullable
from information_schema.columns
where table_schema = 'public'
  and table_name in ('plans', 'orders', 'subscriptions', 'admin_audit_logs')
order by table_name, ordinal_position;

-- 2) Inspect the existing profiles table without changing it.
select column_name, data_type, is_nullable
from information_schema.columns
where table_schema = 'public' and table_name = 'profiles'
order by ordinal_position;

-- 3) Confirm RLS is enabled on each commerce table.
select c.relname as table_name, c.relrowsecurity as rls_enabled,
       c.relforcerowsecurity as rls_forced
from pg_class c
join pg_namespace n on n.oid = c.relnamespace
where n.nspname = 'public'
  and c.relname in ('plans', 'orders', 'subscriptions', 'admin_audit_logs')
order by c.relname;

-- 4) Inspect the exact policies installed on the commerce tables.
select schemaname, tablename, policyname, permissive, roles,
       cmd, qual, with_check
from pg_policies
where schemaname = 'public'
  and tablename in ('plans', 'orders', 'subscriptions', 'admin_audit_logs')
order by tablename, policyname;

-- 5) Inspect table-level privileges for browser roles.
-- Expected: anon/authenticated can SELECT active plans; authenticated can
-- SELECT orders/subscriptions; neither browser role can write these tables.
select grantee, table_name, privilege_type
from information_schema.role_table_grants
where table_schema = 'public'
  and table_name in ('plans', 'orders', 'subscriptions', 'admin_audit_logs')
  and grantee in ('anon', 'authenticated')
order by table_name, grantee, privilege_type;

-- 6) Inspect constraints and indexes.
select t.relname as table_name, con.conname as constraint_name,
       con.contype as constraint_type, pg_get_constraintdef(con.oid) as definition
from pg_constraint con
join pg_class t on t.oid = con.conrelid
join pg_namespace n on n.oid = t.relnamespace
where n.nspname = 'public'
  and t.relname in ('plans', 'orders', 'subscriptions', 'admin_audit_logs')
order by t.relname, con.conname;

select schemaname, tablename, indexname, indexdef
from pg_indexes
where schemaname = 'public'
  and tablename in ('plans', 'orders', 'subscriptions', 'admin_audit_logs')
order by tablename, indexname;

-- 7) Count rows. These are database counts, not demo or payment claims.
select 'plans' as table_name, count(*) as row_count from public.plans
union all
select 'orders', count(*) from public.orders
union all
select 'subscriptions', count(*) from public.subscriptions
union all
select 'admin_audit_logs', count(*) from public.admin_audit_logs;
