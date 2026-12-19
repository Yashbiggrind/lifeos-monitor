-- LIFEOS Digital Wellbeing schema. Run in Supabase > SQL Editor. Safe to re-run.
create table if not exists public.wb_app_daily (
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  device_id text not null, day date not null, package text not null, app_name text not null,
  event_ms bigint not null default 0, system_ms bigint, launches int not null default 0,
  first_ms bigint, last_ms bigint, category text, updated_at timestamptz not null default now(),
  primary key (user_id, device_id, day, package));
create table if not exists public.wb_hourly (
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  device_id text not null, day date not null, hour smallint not null check (hour between 0 and 23),
  fg_ms bigint not null default 0, screen_ms bigint, updated_at timestamptz not null default now(),
  primary key (user_id, device_id, day, hour));
create table if not exists public.wb_screen_daily (
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  device_id text not null, day date not null, fg_ms bigint not null default 0,
  interactive_ms bigint, noninteractive_ms bigint, locked_ms bigint, system_fg_ms bigint,
  updated_at timestamptz not null default now(), primary key (user_id, device_id, day));
create table if not exists public.wb_sync_status (
  user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
  device_id text not null, device_name text, last_collect_at bigint, last_sync_at bigint,
  permission_ok boolean, paused boolean, tz text, updated_at timestamptz not null default now(),
  primary key (user_id, device_id));
create index if not exists wb_app_daily_day on public.wb_app_daily (user_id, day);
create index if not exists wb_hourly_day on public.wb_hourly (user_id, day);

create or replace function public.wb_touch() returns trigger language plpgsql as $$
begin new.updated_at = now(); return new; end $$;
do $$ declare t text; begin
  foreach t in array array['wb_app_daily','wb_hourly','wb_screen_daily','wb_sync_status'] loop
    execute format('alter table public.%I enable row level security', t);
    execute format('drop policy if exists "own rows" on public.%I', t);
    execute format('create policy "own rows" on public.%I for all to authenticated using (user_id = auth.uid()) with check (user_id = auth.uid())', t);
    execute format('drop trigger if exists touch on public.%I', t);
    execute format('create trigger touch before update on public.%I for each row execute function public.wb_touch()', t);
    execute format('grant select, insert, update, delete on public.%I to authenticated', t);
  end loop; end $$;
