-- MyStore Enterprise foundation: tenant-owned stores with multiple branches.
-- Metadata only: this migration does not move operational datasets to Supabase.
-- Operational products, stock, sales, customers and finance remain on the Owner device.

create table if not exists public.branches (
  id uuid primary key default gen_random_uuid(),
  store_id uuid not null references public.stores(id) on delete cascade,
  name text not null check (length(trim(name)) between 1 and 100),
  code text,
  is_active boolean not null default true,
  created_at timestamptz not null default now(),
  unique (store_id, id),
  unique (store_id, name)
);

alter table public.profiles
  add column if not exists branch_id uuid;

-- Create a default branch for every existing tenant and assign existing profiles.
insert into public.branches (store_id, name, code)
select s.id, 'Cabang Utama', 'MAIN'
from public.stores s
where not exists (select 1 from public.branches b where b.store_id = s.id);

update public.profiles p
set branch_id = b.id
from public.branches b
where b.store_id = p.store_id and p.branch_id is null;

alter table public.profiles
  drop constraint if exists profiles_branch_store_fk;
alter table public.profiles
  add constraint profiles_branch_store_fk
  foreign key (store_id, branch_id)
  references public.branches(store_id, id)
  on delete restrict;

create index if not exists branches_store_active_idx
  on public.branches(store_id, is_active);
create index if not exists profiles_store_branch_idx
  on public.profiles(store_id, branch_id);

alter table public.branches enable row level security;

drop policy if exists "members read own store branches" on public.branches;
create policy "members read own store branches" on public.branches
for select to authenticated
using (store_id = public.current_store_id());

drop policy if exists "owners create own store branches" on public.branches;
create policy "owners create own store branches" on public.branches
for insert to authenticated
with check (
  store_id = public.current_store_id()
  and public.is_store_owner()
);

drop policy if exists "owners update own store branches" on public.branches;
create policy "owners update own store branches" on public.branches
for update to authenticated
using (store_id = public.current_store_id() and public.is_store_owner())
with check (store_id = public.current_store_id() and public.is_store_owner());

-- The Owner may create a branch only inside their own tenant.
create or replace function public.create_store_branch(p_name text, p_code text default null)
returns public.branches
language plpgsql
security invoker
set search_path = public
as $$
declare
  v_store_id uuid;
  v_branch public.branches;
begin
  if auth.uid() is null or not public.is_store_owner() then
    raise exception 'Only an authenticated active Owner can create branches';
  end if;

  select store_id into v_store_id
  from public.profiles
  where id = auth.uid() and is_active = true and role = 'owner';

  if v_store_id is null then
    raise exception 'Owner tenant not found';
  end if;

  if p_name is null or length(trim(p_name)) = 0 then
    raise exception 'Branch name is required';
  end if;

  insert into public.branches(store_id, name, code)
  values (v_store_id, trim(p_name), nullif(trim(coalesce(p_code,'')), ''))
  returning * into v_branch;

  return v_branch;
end;
$$;

revoke all on function public.create_store_branch(text,text) from public, anon;
grant execute on function public.create_store_branch(text,text) to authenticated;

comment on table public.branches is
  'Branch identity and access metadata only. Operational data remains local on the Owner device.';
