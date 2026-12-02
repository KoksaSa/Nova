-- =====================================================================
-- Нова — связка устройств по QR-коду.
--
-- Задача: телефон уже вошёл в аккаунт, а компьютер — ещё нет. Пользователь наводит камеру
-- телефона на QR на экране компьютера, и компьютер входит в тот же аккаунт. Пароль нигде не вводится,
-- токены телефона по сети не передаются: телефон выдаёт компьютеру одноразовый вход,
-- а тот меняет его на собственную сессию (GoTrue /auth/v1/verify → type=magiclink).
--
-- Как это устроено:
--  * Компьютер (анонимно) создаёт заявку device_link_create: короткий код + хеш секрета.
--    Секрет остаётся только на компьютере, в QR уезжает один код.
--  * Телефон под своей сессией вызывает edge-функцию device-link: она выпускает одноразовый вход
--    для email пользователя и кладёт его в заявку через device_link_confirm.
--  * Компьютер забирает вход через device_link_claim (нужны код И секрет) — заявка удаляется.
--
-- Таблица закрыта: клиенты не читают её напрямую, только через функции.
-- =====================================================================

create table if not exists public.device_links (
  code         text primary key check (code ~ '^[2-9A-HJKMNP-Z]{8}$'),
  secret_hash  text not null,
  token_hash   text,
  email        text,
  user_id      uuid references auth.users (id) on delete cascade,
  expires_at   timestamptz not null,
  confirmed_at timestamptz,
  claimed_at   timestamptz,
  created_at   timestamptz not null default now()
);

create index if not exists device_links_expires_idx on public.device_links (expires_at);

alter table public.device_links enable row level security;
-- Ни одной политики: читать и писать можно только через функции ниже (security definer).
drop policy if exists device_links_deny on public.device_links;
revoke all on public.device_links from anon, authenticated;

-- Более поздние миграции меняют набор колонок и параметров этих функций, а скрипт прогоняет
-- файлы повторно (проверка идемпотентности). Поэтому удаляем прежние версии, а не заменяем:
-- у device_link_claim возвращаемый набор колонок со временем меняется, и replace упадёт.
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
     where n.nspname = 'public' and p.proname = 'device_link_confirm'
  ) then
    execute 'drop function public.device_link_confirm(text, text)';
  end if;
end;
$$;

-- 1) Компьютер создаёт заявку. Возвращает момент истечения.
create or replace function public.device_link_create(
  p_code text,
  p_secret_hash text,
  p_ttl_seconds integer default 300
)
returns timestamptz
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_code text := upper(trim(coalesce(p_code, '')));
  v_expires timestamptz;
begin
  if v_code !~ '^[2-9A-HJKMNP-Z]{8}$' then
    raise exception 'device_link: неверный код' using errcode = '22023';
  end if;
  if p_secret_hash is null or char_length(p_secret_hash) < 32 then
    raise exception 'device_link: неверный секрет' using errcode = '22023';
  end if;

  v_expires := now() + make_interval(secs => greatest(60, least(coalesce(p_ttl_seconds, 300), 900)));

  -- Просроченные и давно использованные заявки не копятся.
  delete from public.device_links
   where expires_at < now()
      or (claimed_at is not null and claimed_at < now() - interval '1 hour');

  insert into public.device_links as d (code, secret_hash, expires_at)
  values (v_code, p_secret_hash, v_expires)
  on conflict (code) do update
     set secret_hash = excluded.secret_hash,
         expires_at = excluded.expires_at,
         token_hash = null,
         email = null,
         user_id = null,
         confirmed_at = null,
         claimed_at = null;

  return v_expires;
end;
$$;

-- 2) Телефон подтверждает код: кладёт одноразовый вход, выпущенный для его же аккаунта.
--    Вызывается под сессией пользователя — иначе auth.uid() пуст и функция откажет.
create or replace function public.device_link_confirm(
  p_code text,
  p_token_hash text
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

-- 3) Компьютер забирает вход. Нужны код и секрет; заявка удаляется — повторно вход не получить.
create or replace function public.device_link_claim(
  p_code text,
  p_secret_hash text
)
returns table (token_hash text, email text)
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
  return query select v_row.token_hash, v_row.email;
end;
$$;

-- Функции строго по ролям: заявку и получение входа может звать кто угодно (компьютер ещё не вошёл),
-- подтверждение — только вошедший пользователь.
revoke all on function public.device_link_create(text, text, integer) from public;
revoke all on function public.device_link_confirm(text, text) from public;
revoke all on function public.device_link_claim(text, text) from public;
grant execute on function public.device_link_create(text, text, integer) to anon, authenticated;
grant execute on function public.device_link_confirm(text, text) to authenticated;
grant execute on function public.device_link_claim(text, text) to anon, authenticated;
