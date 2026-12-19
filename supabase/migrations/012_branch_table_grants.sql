-- Grant the authenticated Owner the table privileges required by the
-- RLS-protected branch selector and create_store_branch SECURITY INVOKER RPC.
-- RLS policies in 010_multi_owner_branches.sql continue to restrict rows to
-- the caller's own store and Owner role.
grant select, insert, update on table public.branches to authenticated;
