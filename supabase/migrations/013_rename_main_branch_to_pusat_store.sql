-- Rename each tenant's original default branch without changing its UUID.
-- Local operational data is keyed by branch UUID, so existing branch data remains attached.
update public.branches as old_branch
set name = 'Pusat Store',
    code = coalesce(nullif(trim(old_branch.code), ''), 'MAIN')
where old_branch.name = 'Cabang Utama'
  and not exists (
    select 1
    from public.branches as already_named
    where already_named.store_id = old_branch.store_id
      and already_named.name = 'Pusat Store'
      and already_named.id <> old_branch.id
  );

comment on column public.branches.name is
  'Branch display name. The original default branch is displayed as Pusat Store.';
