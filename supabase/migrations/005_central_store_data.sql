-- Central shared MyStore datasets. Owner device is the authoritative editor;
-- all authenticated members of the same store can read the shared snapshot.
create table if not exists public.store_data (
  store_id uuid not null references public.stores(id) on delete cascade,
  dataset text not null check (dataset in ('products','customers','expenses','moves')),
  payload jsonb not null default '[]'::jsonb,
  updated_by uuid not null references public.profiles(id),
  updated_at timestamptz not null default now(),
  primary key(store_id,dataset)
);
alter table public.store_data enable row level security;
drop policy if exists "members read shared store datasets" on public.store_data;
create policy "members read shared store datasets" on public.store_data
for select to authenticated using (store_id=public.current_store_id());
drop policy if exists "owners write shared store datasets" on public.store_data;
create policy "owners write shared store datasets" on public.store_data
for all to authenticated
using (store_id=public.current_store_id() and public.is_store_owner())
with check (store_id=public.current_store_id() and public.is_store_owner());
