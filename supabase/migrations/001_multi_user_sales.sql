-- MyStore multi-user foundation (Supabase / PostgreSQL)
-- Run in Supabase SQL Editor. Do not expose service_role keys in the Android app.

create extension if not exists pgcrypto;

create table if not exists public.stores (
  id uuid primary key default gen_random_uuid(),
  name text not null,
  created_at timestamptz not null default now()
);

create table if not exists public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  store_id uuid not null references public.stores(id) on delete restrict,
  full_name text not null,
  role text not null check (role in ('owner','employee')),
  is_active boolean not null default true,
  created_at timestamptz not null default now()
);

create table if not exists public.sales (
  id uuid primary key default gen_random_uuid(),
  store_id uuid not null references public.stores(id) on delete restrict,
  invoice text not null,
  cashier_id uuid not null references public.profiles(id) on delete restrict,
  sold_at timestamptz not null default now(),
  subtotal numeric(14,2) not null check (subtotal >= 0),
  discount numeric(14,2) not null default 0 check (discount >= 0),
  total numeric(14,2) not null check (total >= 0),
  cost numeric(14,2) not null default 0 check (cost >= 0),
  payment_method text not null,
  customer_name text,
  unique(store_id, invoice)
);

create table if not exists public.sale_items (
  id uuid primary key default gen_random_uuid(),
  sale_id uuid not null references public.sales(id) on delete cascade,
  product_id text,
  product_name text not null,
  quantity integer not null check (quantity > 0),
  unit_price numeric(14,2) not null check (unit_price >= 0),
  unit_cost numeric(14,2) not null default 0 check (unit_cost >= 0)
);

create index if not exists profiles_store_id_idx on public.profiles(store_id);
create index if not exists sales_store_sold_at_idx on public.sales(store_id, sold_at desc);
create index if not exists sales_cashier_idx on public.sales(cashier_id, sold_at desc);
create index if not exists sale_items_sale_id_idx on public.sale_items(sale_id);

create or replace function public.current_store_id()
returns uuid
language sql
stable
security definer
set search_path = public
as $$
  select store_id from public.profiles
  where id = auth.uid() and is_active = true
  limit 1;
$$;

create or replace function public.is_store_owner()
returns boolean
language sql
stable
security definer
set search_path = public
as $$
  select exists (
    select 1 from public.profiles
    where id = auth.uid()
      and is_active = true
      and role = 'owner'
  );
$$;

alter table public.stores enable row level security;
alter table public.profiles enable row level security;
alter table public.sales enable row level security;
alter table public.sale_items enable row level security;

drop policy if exists "members read own store" on public.stores;
create policy "members read own store" on public.stores
for select to authenticated
using (id = public.current_store_id());

drop policy if exists "members read store profiles" on public.profiles;
create policy "members read store profiles" on public.profiles
for select to authenticated
using (store_id = public.current_store_id());

drop policy if exists "owners manage store profiles" on public.profiles;
create policy "owners manage store profiles" on public.profiles
for all to authenticated
using (store_id = public.current_store_id() and public.is_store_owner())
with check (store_id = public.current_store_id() and public.is_store_owner());

drop policy if exists "owners read all store sales" on public.sales;
create policy "owners read all store sales" on public.sales
for select to authenticated
using (store_id = public.current_store_id() and public.is_store_owner());

drop policy if exists "employees read own sales" on public.sales;
create policy "employees read own sales" on public.sales
for select to authenticated
using (store_id = public.current_store_id() and cashier_id = auth.uid());

drop policy if exists "signed in staff create own sales" on public.sales;
create policy "signed in staff create own sales" on public.sales
for insert to authenticated
with check (
  store_id = public.current_store_id()
  and cashier_id = auth.uid()
  and exists (
    select 1 from public.profiles p
    where p.id = auth.uid() and p.store_id = sales.store_id and p.is_active = true
  )
);

drop policy if exists "owners update store sales" on public.sales;
create policy "owners update store sales" on public.sales
for update to authenticated
using (store_id = public.current_store_id() and public.is_store_owner())
with check (store_id = public.current_store_id() and public.is_store_owner());

drop policy if exists "owners delete store sales" on public.sales;
create policy "owners delete store sales" on public.sales
for delete to authenticated
using (store_id = public.current_store_id() and public.is_store_owner());

drop policy if exists "read sale items by sale access" on public.sale_items;
create policy "read sale items by sale access" on public.sale_items
for select to authenticated
using (exists (
  select 1 from public.sales s
  where s.id = sale_items.sale_id
    and s.store_id = public.current_store_id()
    and (public.is_store_owner() or s.cashier_id = auth.uid())
));

drop policy if exists "insert sale items for own sale" on public.sale_items;
create policy "insert sale items for own sale" on public.sale_items
for insert to authenticated
with check (exists (
  select 1 from public.sales s
  where s.id = sale_items.sale_id
    and s.store_id = public.current_store_id()
    and s.cashier_id = auth.uid()
));

drop policy if exists "owners manage sale items" on public.sale_items;
create policy "owners manage sale items" on public.sale_items
for all to authenticated
using (exists (
  select 1 from public.sales s
  where s.id = sale_items.sale_id
    and s.store_id = public.current_store_id()
    and public.is_store_owner()
))
with check (exists (
  select 1 from public.sales s
  where s.id = sale_items.sale_id
    and s.store_id = public.current_store_id()
    and public.is_store_owner()
));

-- Bootstrap instructions:
-- 1) Create the first user in Supabase Authentication.
-- 2) Insert a store row and copy its UUID.
-- 3) Insert that user's profile with role='owner' and the store UUID.
-- 4) Create employee Auth users only through a trusted server/Edge Function
--    using the service_role secret; never from client-side JavaScript.
