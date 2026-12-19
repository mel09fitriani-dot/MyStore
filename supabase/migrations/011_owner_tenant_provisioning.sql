-- Provision a separate tenant for every newly registered Owner.
-- Callable only by the trusted register-owner Edge Function using service_role.
create or replace function public.create_owner_tenant(
  p_user_id uuid,
  p_full_name text,
  p_store_name text,
  p_branch_name text default 'Cabang Utama'
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_store_id uuid;
  v_branch_id uuid;
begin
  if p_user_id is null then
    raise exception 'User ID is required';
  end if;
  if exists (select 1 from public.profiles where id = p_user_id) then
    raise exception 'This account already has a store profile';
  end if;

  insert into public.stores(name)
  values (coalesce(nullif(trim(p_store_name),''),'MyStore'))
  returning id into v_store_id;

  insert into public.branches(store_id,name,code)
  values (v_store_id,coalesce(nullif(trim(p_branch_name),''),'Cabang Utama'),'MAIN')
  returning id into v_branch_id;

  insert into public.profiles(id,store_id,branch_id,full_name,role,is_active)
  values (
    p_user_id,
    v_store_id,
    v_branch_id,
    coalesce(nullif(trim(p_full_name),''),'Owner'),
    'owner',
    true
  );

  return jsonb_build_object(
    'success',true,
    'store_id',v_store_id,
    'branch_id',v_branch_id
  );
end;
$$;

revoke all on function public.create_owner_tenant(uuid,text,text,text) from public, anon, authenticated;
grant execute on function public.create_owner_tenant(uuid,text,text,text) to service_role;
