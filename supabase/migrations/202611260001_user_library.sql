-- Run once in the Supabase SQL editor for this project.
create table if not exists public.user_library (
  user_id uuid primary key references auth.users(id) on delete cascade,
  payload jsonb not null default '{"routes":[],"trips":[]}'::jsonb,
  updated_at timestamptz not null default now()
);

alter table public.user_library enable row level security;
revoke all on table public.user_library from anon;
grant select, insert, update on table public.user_library to authenticated;

drop policy if exists "read own library" on public.user_library;
create policy "read own library" on public.user_library
  for select to authenticated using ((select auth.uid()) = user_id);

drop policy if exists "insert own library" on public.user_library;
create policy "insert own library" on public.user_library
  for insert to authenticated with check ((select auth.uid()) = user_id);

drop policy if exists "update own library" on public.user_library;
create policy "update own library" on public.user_library
  for update to authenticated using ((select auth.uid()) = user_id)
  with check ((select auth.uid()) = user_id);
