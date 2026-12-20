create or replace function public.permanently_delete_store_branch(
  p_owner_id uuid,
  p_branch_id uuid,
  p_fallback_branch_id uuid
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_store_id uuid;
  v_branch public.branches%rowtype;
  v_employee_ids uuid[];
  v_active_count integer;
begin
  select store_id into v_store_id
  from public.profiles
  where id = p_owner_id
    and role = 'owner'
    and is_active = true;

  if v_store_id is null then
    raise exception 'Hanya Owner aktif yang dapat menghapus cabang.';
  end if;

  select * into v_branch
  from public.branches
  where id = p_branch_id
    and store_id = v_store_id
  for update;

  if not found then
    raise exception 'Cabang tidak ditemukan pada toko ini.';
  end if;

  if upper(coalesce(v_branch.code, '')) = 'MAIN'
     or lower(coalesce(v_branch.name, '')) = 'pusat store' then
    raise exception 'Pusat Store adalah cabang utama dan tidak dapat dihapus.';
  end if;

  select count(*) into v_active_count
  from public.branches
  where store_id = v_store_id and is_active = true;

  if v_active_count <= 1 then
    raise exception 'Toko harus memiliki minimal satu cabang aktif.';
  end if;

  if p_fallback_branch_id is null
     or p_fallback_branch_id = p_branch_id
     or not exists (
       select 1 from public.branches
       where id = p_fallback_branch_id
         and store_id = v_store_id
         and is_active = true
     ) then
    raise exception 'Cabang pengganti tidak valid.';
  end if;

  select coalesce(array_agg(id), array[]::uuid[]) into v_employee_ids
  from public.profiles
  where store_id = v_store_id
    and branch_id = p_branch_id
    and role = 'employee';

  update public.profiles
  set branch_id = p_fallback_branch_id
  where id = p_owner_id
    and store_id = v_store_id
    and branch_id = p_branch_id;

  delete from public.profiles
  where store_id = v_store_id
    and branch_id = p_branch_id
    and role = 'employee';

  delete from public.branches
  where id = p_branch_id
    and store_id = v_store_id;

  return jsonb_build_object(
    'success', true,
    'branch_id', p_branch_id,
    'branch_name', v_branch.name,
    'employee_ids', to_jsonb(v_employee_ids)
  );
end;
$$;

revoke all on function public.permanently_delete_store_branch(uuid, uuid, uuid) from public, anon, authenticated;
grant execute on function public.permanently_delete_store_branch(uuid, uuid, uuid) to service_role;
