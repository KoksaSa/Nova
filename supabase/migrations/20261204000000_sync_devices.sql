-- =====================================================================
-- Устройства аккаунта: телефон и компьютеры, которые обмениваются записями.
--
-- В приложении видно, на каких устройствах есть Нова с этим аккаунтом, когда
-- каждое из них последний раз выходило на связь, и любое можно отвязать.
-- Отвязанное устройство при следующем обмене выходит из аккаунта и забывает
-- ключ шифрования.
--
-- Здесь нет содержимого записей — только имя устройства, платформа и время,
-- поэтому строки не шифруются (иначе список не показать до ввода пароля).
-- =====================================================================

create table if not exists public.sync_devices (
  id uuid primary key,
  user_id uuid not null default auth.uid() references auth.users (id) on delete cascade,
  name text not null default '' check (char_length(name) <= 120),
  platform text not null default '' check (char_length(platform) <= 32),
  revoked boolean not null default false,
  last_seen timestamptz not null default now(),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  server_updated_at timestamptz not null default clock_timestamp()
);

-- Отдельный сторож вместо nova_sync_guard: last-write-wins здесь нельзя применять.
-- Устройство отмечается каждые несколько минут, и его метка времени легко «новее»
-- отвязки, сделанной с другого устройства. Отвязка должна доходить всегда.
create or replace function public.sync_device_guard()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  if tg_op = 'UPDATE' then
    new.user_id := old.user_id;
    -- Снять отвязку может только явная повторная привязка: клиент удаляет строку и вставляет заново.
    if old.revoked then
      new.revoked := true;
    end if;
  else
    new.user_id := coalesce(new.user_id, auth.uid());
  end if;
  new.server_updated_at := clock_timestamp();
  return new;
end;
$$;

revoke execute on function public.sync_device_guard() from public, anon, authenticated;

create index if not exists sync_devices_user_idx on public.sync_devices (user_id, server_updated_at);

drop trigger if exists nova_sync_guard on public.sync_devices;
drop trigger if exists sync_device_guard on public.sync_devices;
create trigger sync_device_guard before insert or update on public.sync_devices
  for each row execute function public.sync_device_guard();

alter table public.sync_devices enable row level security;
revoke all on public.sync_devices from anon;
grant select, insert, update, delete on public.sync_devices to authenticated;

drop policy if exists sync_devices_select_own on public.sync_devices;
create policy sync_devices_select_own on public.sync_devices
  for select to authenticated using (user_id = (select auth.uid()));

drop policy if exists sync_devices_insert_own on public.sync_devices;
create policy sync_devices_insert_own on public.sync_devices
  for insert to authenticated with check (user_id = (select auth.uid()));

drop policy if exists sync_devices_update_own on public.sync_devices;
create policy sync_devices_update_own on public.sync_devices
  for update to authenticated using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));

drop policy if exists sync_devices_delete_own on public.sync_devices;
create policy sync_devices_delete_own on public.sync_devices
  for delete to authenticated using (user_id = (select auth.uid()));
