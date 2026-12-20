-- The create-employee Edge Function validates branch ownership with its
-- service-role client. Explicitly grant table access; BYPASSRLS does not
-- replace PostgreSQL table privileges.
grant usage on schema public to service_role;
grant select on table public.branches to service_role;
