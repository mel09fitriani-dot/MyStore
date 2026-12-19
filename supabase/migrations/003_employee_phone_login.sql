-- MyStore employee phone login and generated employee identifiers
alter table public.profiles add column if not exists phone text;
alter table public.profiles add column if not exists employee_code text;
create unique index if not exists profiles_employee_code_uidx on public.profiles(employee_code) where employee_code is not null;
create unique index if not exists profiles_phone_uidx on public.profiles(phone) where phone is not null;
