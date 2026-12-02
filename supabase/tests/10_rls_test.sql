-- =====================================================================
-- Тесты безопасности (RLS) и логики синхронизации на уровне БД.
-- Запуск: scripts/test-supabase.sh (в CI — на PostgreSQL 16).
-- Любая ошибка/проваленный assert останавливает выполнение (ON_ERROR_STOP).
-- =====================================================================
\set ON_ERROR_STOP on
\set QUIET on

insert into auth.users (id, email) values
  ('aaaaaaaa-0000-0000-0000-000000000001', 'alice@example.com'),
  ('bbbbbbbb-0000-0000-0000-000000000002', 'bob@example.com')
on conflict do nothing;

-- 0. RLS включён на ВСЕХ таблицах схемы public.
do $$
declare missing text;
begin
  select string_agg(relname, ', ') into missing
  from pg_class c join pg_namespace n on n.oid = c.relnamespace
  where n.nspname = 'public' and c.relkind = 'r' and not c.relrowsecurity;
  assert missing is null, 'RLS выключен на таблицах: ' || missing;
end $$;

-- 1. Алиса создаёт данные; user_id проставляется сервером.
begin;
set local role authenticated;
select set_config('request.jwt.claims', '{"sub":"aaaaaaaa-0000-0000-0000-000000000001","role":"authenticated"}', true) \g /dev/null
insert into public.notes (id, kind, title, content, created_at, updated_at)
  values ('10000000-0000-0000-0000-000000000001', 'idea', 'Приложение для холодильника', 'учёт продуктов', now(), '2026-09-25T10:00:00Z');
insert into public.expenses (id, amount_minor, currency, category, occurred_on, updated_at)
  values ('20000000-0000-0000-0000-000000000001', 85000, 'RUB', 'Продукты', '2026-09-25', now());
insert into public.memories (id, content, category) values ('30000000-0000-0000-0000-000000000001', 'Секрет Алисы', 'fact');
insert into public.tasks (id, title) values ('40000000-0000-0000-0000-000000000001', 'Купить молоко');
insert into public.reminders (id, text, trigger_at, recurrence) values ('50000000-0000-0000-0000-000000000001', 'Почта', now() + interval '1 day', 'FREQ=WEEKLY;INTERVAL=1;BYDAY=MO;TIME=09:00');
insert into public.conversation_messages (id, conversation_id, role, content) values ('60000000-0000-0000-0000-000000000001', gen_random_uuid(), 'user', 'привет');
insert into public.profiles (id, assistant_name, ai_provider) values ('aaaaaaaa-0000-0000-0000-000000000001', 'Нова', 'openai');
do $$ begin
  assert (select user_id from public.notes where id = '10000000-0000-0000-0000-000000000001') = 'aaaaaaaa-0000-0000-0000-000000000001', 'user_id не проставлен';
  assert (select count(*) from public.notes) = 1, 'Алиса должна видеть свою заметку';
end $$;
commit;

-- 2. Боб не видит, не меняет и не удаляет чужие данные.
begin;
set local role authenticated;
select set_config('request.jwt.claims', '{"sub":"bbbbbbbb-0000-0000-0000-000000000002","role":"authenticated"}', true) \g /dev/null
do $$
declare n int;
begin
  assert (select count(*) from public.notes) = 0, 'Боб видит чужие заметки';
  assert (select count(*) from public.expenses) = 0, 'Боб видит чужие расходы';
  assert (select count(*) from public.memories) = 0, 'Боб видит чужую память';
  assert (select count(*) from public.tasks) = 0, 'Боб видит чужие задачи';
  assert (select count(*) from public.reminders) = 0, 'Боб видит чужие напоминания';
  assert (select count(*) from public.conversation_messages) = 0, 'Боб видит чужую историю';
  assert (select count(*) from public.profiles) = 0, 'Боб видит чужой профиль';

  update public.notes set title = 'взлом', updated_at = now() + interval '1 year' where id = '10000000-0000-0000-0000-000000000001';
  get diagnostics n = row_count;
  assert n = 0, 'Боб изменил чужую заметку';

  delete from public.expenses where id = '20000000-0000-0000-0000-000000000001';
  get diagnostics n = row_count;
  assert n = 0, 'Боб удалил чужой расход';
end $$;

-- 2a. Вставка от имени другого пользователя запрещена.
do $$ begin
  begin
    insert into public.notes (id, user_id, title) values (gen_random_uuid(), 'aaaaaaaa-0000-0000-0000-000000000001', 'подброс');
    raise exception 'Боб вставил строку от имени Алисы';
  exception when insufficient_privilege then null;
  end;
end $$;

-- 2b. Upsert с id чужой строки (как делает синхронизация) не должен перезаписать её.
do $$ begin
  begin
    insert into public.memories (id, content, category, updated_at)
      values ('30000000-0000-0000-0000-000000000001', 'взлом', 'fact', now() + interval '1 year')
      on conflict (id) do update set content = excluded.content, updated_at = excluded.updated_at;
    raise exception 'Upsert Боба перезаписал чужую строку';
  exception when insufficient_privilege then null;
  end;
end $$;
commit;

-- 3. Анонимный пользователь не имеет доступа вообще.
begin;
set local role anon;
do $$ begin
  begin
    perform count(*) from public.notes;
    raise exception 'anon читает заметки';
  exception when insufficient_privilege then null;
  end;
end $$;
commit;

-- 4. Last-write-wins, неизменность владельца, server_updated_at.
begin;
set local role authenticated;
select set_config('request.jwt.claims', '{"sub":"aaaaaaaa-0000-0000-0000-000000000001","role":"authenticated"}', true) \g /dev/null
do $$
declare before_server timestamptz;
begin
  select server_updated_at into before_server from public.notes where id = '10000000-0000-0000-0000-000000000001';

  -- Более старая версия (пришла с другого устройства с опозданием) игнорируется.
  update public.notes set title = 'старая версия', updated_at = '2026-09-25T09:00:00Z' where id = '10000000-0000-0000-0000-000000000001';
  assert (select title from public.notes where id = '10000000-0000-0000-0000-000000000001') = 'Приложение для холодильника', 'LWW: старая версия перезаписала новую';

  -- Более новая применяется и двигает курсор синхронизации.
  perform pg_sleep(0.01);
  update public.notes set content = 'учёт продуктов\n• штрихкоды', updated_at = '2026-09-25T11:00:00Z' where id = '10000000-0000-0000-0000-000000000001';
  assert (select content from public.notes where id = '10000000-0000-0000-0000-000000000001') like '%штрихкоды%', 'LWW: новая версия не применилась';
  assert (select server_updated_at from public.notes where id = '10000000-0000-0000-0000-000000000001') > before_server, 'server_updated_at не обновился';

  -- Передать запись другому пользователю нельзя.
  begin
    update public.notes set user_id = 'bbbbbbbb-0000-0000-0000-000000000002', updated_at = '2026-09-25T12:00:00Z' where id = '10000000-0000-0000-0000-000000000001';
  exception when insufficient_privilege then null;
  end;
  assert (select user_id from public.notes where id = '10000000-0000-0000-0000-000000000001') = 'aaaaaaaa-0000-0000-0000-000000000001', 'владелец строки изменился';

  -- Мягкое удаление видно владельцу (tombstone для синхронизации).
  update public.tasks set deleted = true, updated_at = now() + interval '1 second' where id = '40000000-0000-0000-0000-000000000001';
  assert (select deleted from public.tasks where id = '40000000-0000-0000-0000-000000000001'), 'tombstone не сохранился';
end $$;

-- 4a. Проверки данных на стороне БД.
do $$ begin
  begin
    insert into public.expenses (id, amount_minor, occurred_on) values (gen_random_uuid(), -100, current_date);
    raise exception 'отрицательная сумма принята';
  exception when check_violation then null;
  end;
  begin
    insert into public.expenses (id, amount_minor, currency, occurred_on) values (gen_random_uuid(), 100, 'рубли', current_date);
    raise exception 'некорректная валюта принята';
  exception when check_violation then null;
  end;
  begin
    insert into public.reminders (id, text, trigger_at, recurrence) values (gen_random_uuid(), 'x', now(), 'DROP TABLE');
    raise exception 'некорректное правило повторения принято';
  exception when check_violation then null;
  end;
end $$;
commit;

-- 5. Пакетная вставка: у строк разные server_updated_at (курсор синхронизации не пропустит строки).
begin;
set local role authenticated;
select set_config('request.jwt.claims', '{"sub":"bbbbbbbb-0000-0000-0000-000000000002","role":"authenticated"}', true) \g /dev/null
insert into public.tasks (id, title) select gen_random_uuid(), 'задача ' || g from generate_series(1, 50) g;
do $$ begin
  assert (select count(distinct server_updated_at) from public.tasks) = 50, 'одинаковые server_updated_at в пакете';
end $$;
commit;

-- 6. Связка устройств по QR: компьютер без входа создаёт заявку, телефон подтверждает её,
--    компьютер забирает одноразовый вход кодом и секретом. Повторно забрать нельзя.
begin;
set local role anon;
select set_config('request.jwt.claims', '{"role":"anon"}', true) \g /dev/null

-- Компьютер: код проверяется, заявка создаётся без входа.
do $$
begin
  begin
    perform public.device_link_create('BAD', repeat('a', 64), 300);
    raise exception 'принят некорректный код';
  exception when invalid_parameter_value then null;
  end;
  perform public.device_link_create('ABCD2345', repeat('a', 64), 300);
end $$;

-- Телефон ещё не подтвердил — забирать нечего.
do $$ begin
  assert (select count(*) from public.device_link_claim('ABCD2345', repeat('a', 64))) = 0, 'вход выдан без подтверждения';
end $$;

-- Телефон (вошедший пользователь) подтверждает код.
set local role authenticated;
select set_config('request.jwt.claims', '{"sub":"aaaaaaaa-0000-0000-0000-000000000001","role":"authenticated"}', true) \g /dev/null
do $$
begin
  assert public.device_link_confirm('ZZZZ9999', repeat('t', 32)) = false, 'подтверждён несуществующий код';
  -- Вместе с подтверждением телефон передаёт ключ шифрования, завёрнутый в секрет из QR.
  assert public.device_link_confirm('ABCD2345', repeat('t', 32), 'wrapped-key-blob') = true, 'код не подтвердился';
  -- Второй раз тот же код подтвердить нельзя: заявка уже заполнена.
  assert public.device_link_confirm('ABCD2345', repeat('u', 32)) = false, 'код подтверждён дважды';
end $$;

-- Компьютер забирает вход: только с верным секретом и только один раз.
set local role anon;
select set_config('request.jwt.claims', '{"role":"anon"}', true) \g /dev/null
do $$
declare v_token text; v_email text; v_blob text; v_again integer;
begin
  assert (select count(*) from public.device_link_claim('ABCD2345', repeat('b', 64))) = 0, 'выдан вход по чужому секрету';
  select token_hash, email, key_blob into v_token, v_email, v_blob from public.device_link_claim('ABCD2345', repeat('a', 64));
  assert v_token = repeat('t', 32), 'компьютер не получил одноразовый вход';
  assert v_email = 'alice@example.com', 'в заявке не тот аккаунт';
  assert v_blob = 'wrapped-key-blob', 'компьютер не получил ключ шифрования';
  select count(*) into v_again from public.device_link_claim('ABCD2345', repeat('a', 64));
  assert v_again = 0, 'вход можно забрать повторно';
end $$;

-- Прямого доступа к таблице и к подтверждению у анонима нет.
do $$
begin
  begin
    perform count(*) from public.device_links;
    raise exception 'таблица device_links читается анонимно';
  exception when insufficient_privilege then null;
  end;
  begin
    perform public.device_link_confirm('ABCD2345', repeat('t', 32));
    raise exception 'аноним подтвердил код';
  exception when insufficient_privilege then null;
  end;
end $$;
-- 7. Устройства аккаунта: Алиса видит свои, Боб — только свои; отвязку нельзя снять
--    отметкой о связи, а повторная привязка (delete + insert) возвращает устройство в список.
set local role authenticated;
select set_config('request.jwt.claims', '{"sub":"aaaaaaaa-0000-0000-0000-000000000001","role":"authenticated"}', true) \g /dev/null
do $$
begin
  insert into public.sync_devices (id, name, platform, last_seen)
  values ('dddddddd-0000-0000-0000-000000000001', 'Pixel 8', 'android', now());

  -- Отметка о связи не должна переписывать чужие поля строки.
  insert into public.sync_devices (id, name, platform, last_seen)
  values ('dddddddd-0000-0000-0000-000000000002', 'DESKTOP-NOVA', 'windows', now())
  on conflict (id) do update set name = excluded.name, platform = excluded.platform, last_seen = excluded.last_seen;
  update public.sync_devices set revoked = true where id = 'dddddddd-0000-0000-0000-000000000002';

  insert into public.sync_devices (id, name, platform, last_seen)
  values ('dddddddd-0000-0000-0000-000000000002', 'DESKTOP-NOVA', 'windows', now())
  on conflict (id) do update set name = excluded.name, platform = excluded.platform, last_seen = excluded.last_seen;

  assert (select revoked from public.sync_devices where id = 'dddddddd-0000-0000-0000-000000000002'),
    'отметка о связи сняла отвязку';
  assert (select count(*) from public.sync_devices) = 2, 'Алиса видит не свои устройства';
end $$;

-- Повторная привязка: строка удаляется и создаётся заново — отвязки больше нет.
delete from public.sync_devices where id = 'dddddddd-0000-0000-0000-000000000002';
insert into public.sync_devices (id, name, platform, last_seen)
values ('dddddddd-0000-0000-0000-000000000002', 'DESKTOP-NOVA', 'windows', now());
do $$ begin
  assert not (select revoked from public.sync_devices where id = 'dddddddd-0000-0000-0000-000000000002'),
    'после повторной привязки устройство всё ещё отвязано';
end $$;

set local role authenticated;
select set_config('request.jwt.claims', '{"sub":"bbbbbbbb-0000-0000-0000-000000000002","role":"authenticated"}', true) \g /dev/null
do $$ begin
  assert (select count(*) from public.sync_devices) = 0, 'Боб видит чужие устройства';
end $$;
commit;

\echo 'RLS и серверные правила синхронизации: все проверки пройдены'
