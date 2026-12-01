-- Lights Map: Supabase schema.
-- Paste this whole file into Supabase → SQL Editor → New query → Run.
-- Safe to re-run.
--
-- Every row belongs to a user (user_id defaults to the signed-in user),
-- and row-level security means each account only sees its own data.
-- To share with family later, add a groups table and widen the policies.

create table if not exists public.sessions (
  id          uuid primary key,
  user_id     uuid not null default auth.uid() references auth.users(id) on delete cascade,
  season      int not null,
  started_at  timestamptz not null,
  ended_at    timestamptz,
  distance_m  double precision,
  created_at  timestamptz not null default now()
);

create table if not exists public.tags (
  id          uuid primary key,
  user_id     uuid not null default auth.uid() references auth.users(id) on delete cascade,
  session_id  uuid references public.sessions(id) on delete set null,
  season      int not null,
  ts          timestamptz not null,
  lat         double precision not null,
  lng         double precision not null,
  accuracy    real,
  speed       real,
  heading     real,
  starred     boolean not null default false,
  source      text not null default 'phone',
  deleted     boolean not null default false,
  updated_at  timestamptz not null default now()
);

create table if not exists public.breadcrumbs (
  session_id  uuid not null references public.sessions(id) on delete cascade,
  ts          timestamptz not null,
  user_id     uuid not null default auth.uid() references auth.users(id) on delete cascade,
  lat         double precision not null,
  lng         double precision not null,
  accuracy    real,
  speed       real,
  heading     real,
  primary key (session_id, ts)
);

create index if not exists tags_user_season on public.tags (user_id, season);
create index if not exists sessions_user_started on public.sessions (user_id, started_at);

alter table public.sessions    enable row level security;
alter table public.tags        enable row level security;
alter table public.breadcrumbs enable row level security;

drop policy if exists "own sessions" on public.sessions;
create policy "own sessions" on public.sessions
  for all to authenticated
  using (user_id = auth.uid()) with check (user_id = auth.uid());

drop policy if exists "own tags" on public.tags;
create policy "own tags" on public.tags
  for all to authenticated
  using (user_id = auth.uid()) with check (user_id = auth.uid());

drop policy if exists "own breadcrumbs" on public.breadcrumbs;
create policy "own breadcrumbs" on public.breadcrumbs
  for all to authenticated
  using (user_id = auth.uid()) with check (user_id = auth.uid());

-- Newer projects don't always grant table access to signed-in users automatically.
grant usage on schema public to authenticated;
grant select, insert, update, delete
  on public.sessions, public.tags, public.breadcrumbs
  to authenticated;
