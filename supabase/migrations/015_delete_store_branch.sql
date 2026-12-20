create or replace function public.delete_store_branch(p_branch_id uuid)
returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
  v_store_id uuid;
  v_branch public.branches%rowtype;
  v_employee_count integer;
  v_active_count integer;
begin
  select store_id into v_store_id
  from public.profiles
  where id = auth.uid()
    and role = 'owner'
    and is_active = true;

  if v_store_id is null then
    raise exception 'Hanya Owner aktif yang dapat mengelola cabang.';
  end if;

  select * into v_branch
  from public.branches
  where id = p_branch_id
    and store_id = v_store_id
    and is_active = true
  for update;

  if not found then
    raise exception 'Cabang tidak ditemukan atau sudah nonaktif.';
  end if;

  if upper(coalesce(v_branch.code, '')) = 'MAIN'
     or lower(coalesce(v_branch.name, '')) = 'pusat store' then
    raise exception 'Pusat Store adalah cabang utama dan tidak dapat dihapus.';
  end if;

  select count(*) into v_employee_count
  from public.profiles
  where store_id = v_store_id
    and branch_id = p_branch_id
    and role = 'employee';

  if v_employee_count > 0 then
    raise exception 'Pindahkan seluruh karyawan dari cabang ini sebelum menghapusnya.';
  end if;

  select count(*) into v_active_count
  from public.branches
  where store_id = v_store_id and is_active = true;

  if v_active_count <= 1 then
    raise exception 'Toko harus memiliki minimal satu cabang aktif.';
  end if;

  update public.branches
  set is_active = false
  where id = p_branch_id and store_id = v_store_id;

  return true;
end;
$$;

revoke all on function public.delete_store_branch(uuid) from public;
grant execute on function public.delete_store_branch(uuid) to authenticated;

-- Migration included in Android/backend CI deployment.

-- Final build includes the corrected Excel XML export implementation.
