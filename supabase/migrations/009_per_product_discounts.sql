-- Store per-product discount values for each sale line.
alter table public.sale_items
  add column if not exists discount_amount numeric(14,2) not null default 0 check (discount_amount >= 0),
  add column if not exists line_total numeric(14,2);

update public.sale_items
set line_total = (quantity * unit_price) - discount_amount
where line_total is null;

alter table public.sale_items
  alter column line_total set not null;

create or replace function public.record_sale(
  p_invoice text,
  p_discount numeric,
  p_payment_method text,
  p_customer_name text,
  p_items jsonb
)
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_uid uuid := auth.uid();
  v_store uuid;
  v_sale_id uuid;
  v_subtotal numeric(14,2);
  v_cost numeric(14,2);
  v_discount numeric(14,2);
  v_total numeric(14,2);
  v_item_count integer;
  v_item record;
begin
  if v_uid is null then raise exception 'Authentication required'; end if;
  select store_id into v_store from public.profiles where id = v_uid and is_active = true;
  if v_store is null then raise exception 'Active store profile not found'; end if;
  if coalesce(trim(p_invoice), '') = '' then raise exception 'Invoice is required'; end if;
  if jsonb_typeof(p_items) <> 'array' or jsonb_array_length(p_items) = 0 then raise exception 'Sale must contain at least one item'; end if;
  if p_payment_method not in ('Tunai','Transfer','QRIS','Debit') then raise exception 'Invalid payment method'; end if;

  select count(*)::integer,
    coalesce(sum((value->>'price')::numeric * (value->>'qty')::integer),0),
    coalesce(sum(coalesce((value->>'cost')::numeric,0) * (value->>'qty')::integer),0)
  into v_item_count, v_subtotal, v_cost
  from jsonb_array_elements(p_items) as item(value)
  where coalesce(value->>'name','') <> ''
    and coalesce((value->>'qty')::integer,0) > 0
    and coalesce((value->>'price')::numeric,-1) >= 0
    and coalesce((value->>'cost')::numeric,0) >= 0
    and coalesce((value->>'discount')::numeric,0) >= 0
    and coalesce((value->>'discount')::numeric,0) <= ((value->>'price')::numeric * (value->>'qty')::integer);

  if v_item_count <> jsonb_array_length(p_items) then raise exception 'Invalid sale item data'; end if;
  v_discount := greatest(coalesce(p_discount,0),0);
  if v_discount > v_subtotal then raise exception 'Discount exceeds subtotal'; end if;
  v_total := v_subtotal - v_discount;

  insert into public.sales (store_id, invoice, cashier_id, subtotal, discount, total, cost, payment_method, customer_name)
  values (v_store, p_invoice, v_uid, v_subtotal, v_discount, v_total, v_cost, p_payment_method, nullif(p_customer_name,''))
  on conflict (store_id, invoice) do nothing returning id into v_sale_id;

  if v_sale_id is null then
    select id into v_sale_id from public.sales where store_id = v_store and invoice = p_invoice and cashier_id = v_uid;
    if v_sale_id is not null then return jsonb_build_object('sale_id', v_sale_id, 'already_recorded', true); end if;
    raise exception 'Invoice already exists for another cashier';
  end if;

  for v_item in
    select value->>'id' as product_id, value->>'name' as product_name,
      (value->>'qty')::integer as quantity, (value->>'price')::numeric as unit_price,
      coalesce((value->>'cost')::numeric,0) as unit_cost,
      coalesce((value->>'discount')::numeric,0) as discount_amount
    from jsonb_array_elements(p_items) as item(value)
  loop
    insert into public.sale_items (sale_id, product_id, product_name, quantity, unit_price, unit_cost, discount_amount, line_total)
    values (v_sale_id, v_item.product_id, v_item.product_name, v_item.quantity, v_item.unit_price, v_item.unit_cost,
      v_item.discount_amount, (v_item.quantity * v_item.unit_price) - v_item.discount_amount);
  end loop;
  return jsonb_build_object('sale_id', v_sale_id, 'already_recorded', false);
end;
$$;

revoke all on function public.record_sale(text,numeric,text,text,jsonb) from public;
grant execute on function public.record_sale(text,numeric,text,text,jsonb) to authenticated;
