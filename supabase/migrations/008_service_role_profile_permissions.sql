-- Ensure trusted Edge Functions using SUPABASE_SERVICE_ROLE_KEY can access
-- owner/store profiles even when table privileges were tightened separately.
-- This does not grant any additional access to anon or authenticated clients.
grant usage on schema public to service_role;
grant select, insert, update, delete on table public.profiles to service_role;
grant select, insert, update, delete on table public.stores to service_role;

-- The first-owner bootstrap is only callable by the trusted service role.
revoke all on function public.bootstrap_first_owner(uuid,text,text) from public, anon, authenticated;
grant execute on function public.bootstrap_first_owner(uuid,text,text) to service_role;
