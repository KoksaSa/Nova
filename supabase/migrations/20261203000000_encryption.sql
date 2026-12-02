-- =====================================================================
-- Нова — шифрование данных на устройстве (end-to-end).
--
-- Задача: в базе Supabase не должно быть читаемого текста записей. Владелец проекта,
-- администратор базы или утёкший service-ключ видят только шифротекст — ключа у них нет.
--
-- Как это устроено:
--  * У аккаунта один случайный ключ данных (32 байта). Он создаётся на устройстве
--    и никогда не попадает в базу в открытом виде.
--  * В таблице account_keys хранится соль и ключ данных, завёрнутый ключом из пароля
--    пользователя (PBKDF2-HMAC-SHA256, 150 000 итераций, AES-256-GCM).
--  * Строка синхронизации несёт только служебные поля (id, владелец, метки времени,
--    признак удаления) и колонку enc — зашифрованный JSON с содержимым записи.
--  * Поэтому колонки с данными становятся необязательными: клиент пишет в них NULL,
--    а всё содержимое уезжает в enc.
--  * Поиск и тексты остаются локальными на устройстве — на сервере искать по шифротексту
--    нельзя и не нужно.
-- =====================================================================

-- ---------- 1. Ключ аккаунта ----------

create table if not exists public.account_keys (
  user_id    uuid primary key default auth.uid() references auth.users (id) on delete cascade,
  salt       text not null,
  wrapped    text not null,
  kdf        text not null default 'pbkdf2-sha256-150000',
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

alter table public.account_keys enable row level security;
revoke all on public.account_keys from anon;
grant select, insert, update on public.account_keys to authenticated;

drop policy if exists account_keys_select_own on public.account_keys;
create policy account_keys_select_own on public.account_keys
  for select to authenticated using (user_id = (select auth.uid()));

drop policy if exists account_keys_insert_own on public.account_keys;
create policy account_keys_insert_own on public.account_keys
  for insert to authenticated with check (user_id = (select auth.uid()));

drop policy if exists account_keys_update_own on public.account_keys;
create policy account_keys_update_own on public.account_keys
  for update to authenticated using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));

-- ---------- 2. Колонка шифротекста ----------

do $$
declare
  t text;
begin
  foreach t in array array[
    'notes', 'expenses', 'tasks', 'reminders', 'memories',
    'conversation_messages', 'shopping_items', 'routines', 'profiles'
  ]
  loop
    execute format('alter table public.%I add column if not exists enc text', t);
  end loop;
end;
$$;

-- ---------- 3. Колонки с данными больше не обязательны ----------

alter table public.notes
  alter column kind drop not null,
  alter column title drop not null,
  alter column content drop not null,
  alter column tags drop not null,
  alter column pinned drop not null;

alter table public.expenses
  alter column amount_minor drop not null,
  alter column currency drop not null,
  alter column category drop not null,
  alter column description drop not null,
  alter column occurred_on drop not null;

alter table public.tasks
  alter column title drop not null,
  alter column details drop not null,
  alter column done drop not null;

alter table public.reminders
  alter column text drop not null,
  alter column trigger_at drop not null,
  alter column time_zone drop not null,
  alter column active drop not null;

alter table public.memories
  alter column content drop not null,
  alter column category drop not null;

alter table public.conversation_messages
  alter column conversation_id drop not null,
  alter column role drop not null,
  alter column content drop not null;

alter table public.shopping_items
  alter column list_name drop not null,
  alter column text drop not null,
  alter column done drop not null;

alter table public.routines
  alter column trigger_phrase drop not null,
  alter column commands drop not null;

alter table public.profiles
  alter column assistant_name drop not null;

-- ---------- 4. Передача ключа при связке устройств ----------
-- Телефон, подтверждая код, кладёт ключ данных, завёрнутый в секрет из QR компьютера
-- (HKDF-SHA256 от секрета связки). Секрет знает только компьютер, поэтому ключ
-- расшифрует лишь он; сервер видит только шифротекст.

alter table public.device_links add column if not exists key_blob text;

-- Старые версии функций: у claim изменился набор возвращаемых колонок (появился key_blob),
-- а подтверждение теперь принимает ключ. Пересоздаём, иначе PostgREST не разберётся с перегрузками.
do $$
begin
  if exists (
    select 1 from pg_proc p join pg_namespace n on n.oid = p.pronamespace
     where n.nspname = 'public' and p.proname = 'device_link_claim'
  ) then
    execute 'drop function public.device_link_claim(text, text)';
  end if;
  if exists (
    select 1 from pg_proc p join pg_namespace n on n.oid = p.pronamespace
     where n.nspname = 'public' and p.proname = 'device_link_confirm' and p.pronargs = 2
  ) then
    execute 'drop function public.device_link_confirm(text, text)';
  end if;
end;
$$;
create or replace function public.device_link_confirm(
  p_code text,
  p_token_hash text,
  p_key_blob text default null
)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_uid uuid := auth.uid();
  v_email text;
  v_rows integer;
begin
  if v_uid is null then
    raise exception 'device_link: нужен вход в аккаунт' using errcode = '28000';
  end if;
  if p_token_hash is null or char_length(p_token_hash) < 16 then
    raise exception 'device_link: неверный одноразовый вход' using errcode = '22023';
  end if;

  select email into v_email from auth.users where id = v_uid;

  update public.device_links
     set token_hash = p_token_hash,
         key_blob = p_key_blob,
         user_id = v_uid,
         email = v_email,
         confirmed_at = now()
   where code = upper(trim(p_code))
     and expires_at > now()
     and claimed_at is null
     and token_hash is null;
  get diagnostics v_rows = row_count;
  return v_rows = 1;
end;
$$;

create or replace function public.device_link_claim(
  p_code text,
  p_secret_hash text
)
returns table (token_hash text, email text, key_blob text)
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_row public.device_links;
begin
  if p_code is null or p_secret_hash is null then
    return;
  end if;

  update public.device_links d
     set claimed_at = now()
   where d.code = upper(trim(p_code))
     and d.secret_hash = p_secret_hash
     and d.claimed_at is null
     and d.token_hash is not null
     and d.expires_at > now()
  returning d.* into v_row;

  if v_row.code is null then
    return;
  end if;

  delete from public.device_links where code = v_row.code;
  return query select v_row.token_hash, v_row.email, v_row.key_blob;
end;
$$;

revoke all on function public.device_link_confirm(text, text, text) from public;
revoke all on function public.device_link_claim(text, text) from public;
grant execute on function public.device_link_confirm(text, text, text) to authenticated;
grant execute on function public.device_link_claim(text, text) to anon, authenticated;
