-- Secure first-owner bootstrap: callable only by the service role through the trusted Edge Function.
create or replace function public.bootstrap_first_owner(p_user_id uuid, p_full_name text, p_store_name text)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_store_id uuid;
begin
  perform pg_advisory_xact_lock(hashtext('mystore-first-owner-bootstrap'));
  if exists (select 1 from public.profiles) then
    raise exception 'Owner bootstrap is already initialized';
  end if;
  select id into v_store_id from public.stores order by created_at asc limit 1;
  if v_store_id is null then
    insert into public.stores(name) values (coalesce(nullif(trim(p_store_name),''),'MyStore')) returning id into v_store_id;
  end if;
  insert into public.profiles(id,store_id,full_name,role,is_active)
  values (p_user_id,v_store_id,coalesce(nullif(trim(p_full_name),''),'Owner'),'owner',true);
  return jsonb_build_object('success',true,'store_id',v_store_id);
end;
$$;
revoke all on function public.bootstrap_first_owner(uuid,text,text) from public, anon, authenticated;
grant execute on function public.bootstrap_first_owner(uuid,text,text) to service_role;
