// Связка устройств по QR — серверная часть (Supabase Edge Function, Deno).
//
// Телефон уже вошёл в аккаунт, компьютер — ещё нет. Телефон сканирует QR с кодом компьютера и зовёт
// эту функцию со своей сессией. Функция выпускает одноразовый вход для того же пользователя
// (admin.generateLink type=magiclink) и кладёт его в заявку компьютера через device_link_confirm.
// Компьютер забирает вход кодом и своим секретом и меняет его на собственную сессию — токены
// телефона никуда не передаются, телефон из аккаунта не выходит.
//
// Секреты: SUPABASE_URL, SUPABASE_ANON_KEY и service-ключ — платформа подставляет сама.
import { createClient } from "npm:@supabase/supabase-js@2";

function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

function error(status: number, message: string): Response {
  return json(status, { error: { message } });
}

/**
 * Ключ с правами service_role. Старые проекты отдают SUPABASE_SERVICE_ROLE_KEY,
 * новые — набор ключей в SUPABASE_SECRET_KEYS.
 */
function serviceKey(): string | null {
  const direct = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (direct) return direct;
  for (const name of ["SUPABASE_SECRET_KEYS", "SUPABASE_SECRET_KEY"]) {
    const raw = Deno.env.get(name);
    if (!raw) continue;
    try {
      const parsed = JSON.parse(raw);
      if (typeof parsed === "string") return parsed;
      if (parsed?.default) return String(parsed.default);
    } catch {
      return raw;
    }
  }
  return null;
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return error(405, "only POST");

  const url = Deno.env.get("SUPABASE_URL")!;
  const anon = Deno.env.get("SUPABASE_ANON_KEY")!;
  const service = serviceKey();
  if (!service) return error(503, "Связка устройств не настроена: нет service-ключа");

  // Кто просит: только вошедший пользователь, у которого есть email.
  const auth = req.headers.get("Authorization") ?? "";
  const asUser = createClient(url, anon, { global: { headers: { Authorization: auth } } });
  const { data: { user } } = await asUser.auth.getUser();
  if (!user || (user as { is_anonymous?: boolean }).is_anonymous || !user.email) {
    return error(401, "Войдите в аккаунт Нова на телефоне");
  }

  let body: { code?: unknown; keyBlob?: unknown };
  try {
    body = await req.json();
  } catch {
    return error(400, "Некорректный запрос");
  }
  const code = typeof body.code === "string" ? body.code.trim().toUpperCase() : "";
  if (!/^[2-9A-HJKMNP-Z]{8}$/.test(code)) return error(400, "Некорректный код связки");

  // Ключ шифрования данных, завёрнутый в секрет из QR компьютера. Сервер его не читает —
  // это шифротекст, ключ есть только у компьютера, который показал QR.
  const keyBlob = typeof body.keyBlob === "string" && body.keyBlob.length > 0 && body.keyBlob.length <= 4000
    ? body.keyBlob
    : null;

  // Одноразовый вход для того же пользователя: у компьютера будет своя сессия, а не копия сессии телефона.
  const admin = createClient(url, service, { auth: { persistSession: false, autoRefreshToken: false } });
  const { data, error: linkError } = await admin.auth.admin.generateLink({ type: "magiclink", email: user.email });
  const tokenHash = data?.properties?.hashed_token;
  if (linkError || !tokenHash) {
    return error(502, "Не удалось выпустить вход: " + (linkError?.message ?? "нет token_hash"));
  }

  // Кладём вход в заявку компьютера от имени пользователя: device_link_confirm проверит auth.uid().
  const { data: stored, error: storeError } = await asUser.rpc("device_link_confirm", {
    p_code: code,
    p_token_hash: tokenHash,
    p_key_blob: keyBlob,
  });
  if (storeError) return error(502, "Не удалось подтвердить код: " + storeError.message);
  if (stored !== true) return error(404, "Код не найден или истёк — обновите QR на компьютере");

  return json(200, { ok: true, email: user.email });
});
