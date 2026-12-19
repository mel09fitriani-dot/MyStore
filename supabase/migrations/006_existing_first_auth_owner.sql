-- Allow the first already-created Auth account to become the first Owner.
-- Existing employee/inactive profiles do not block setup; an active Owner does.
create or replace function public.bootstrap_first_owner(p_user_id uuid, p_full_name text, p_store_name text)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_store_id uuid;
  v_existing_role text;
begin
  perform pg_advisory_xact_lock(hashtext('mystore-first-owner-bootstrap'));

  if not exists (select 1 from auth.users where id = p_user_id) then
    raise exception 'Auth user does not exist';
  end if;

  if exists (select 1 from public.profiles where role = 'owner' and is_active = true) then
    raise exception 'An active Owner is already configured';
  end if;

  select role, store_id into v_existing_role, v_store_id
  from public.profiles where id = p_user_id;

  if v_existing_role is not null and v_existing_role <> 'owner' then
    raise exception 'This account is already assigned a non-owner role';
  end if;

  if v_store_id is null then
    select id into v_store_id from public.stores order by created_at asc limit 1;
  end if;
  if v_store_id is null then
    insert into public.stores(name)
    values (coalesce(nullif(trim(p_store_name),''),'MyStore'))
    returning id into v_store_id;
  end if;

  insert into public.profiles(id,store_id,full_name,role,is_active)
  values (p_user_id,v_store_id,coalesce(nullif(trim(p_full_name),''),'Owner'),'owner',true)
  on conflict (id) do update
    set store_id = excluded.store_id,
        full_name = excluded.full_name,
        role = 'owner',
        is_active = true;

  return jsonb_build_object('success',true,'store_id',v_store_id,'owner_id',p_user_id);
end;
$$;
revoke all on function public.bootstrap_first_owner(uuid,text,text) from public, anon, authenticated;
grant execute on function public.bootstrap_first_owner(uuid,text,text) to service_role;
