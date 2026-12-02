package ai.nova.desktop

import ai.nova.core.auth.AuthSession
import ai.nova.core.auth.SessionStore
import ai.nova.core.data.NovaJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Сессия аккаунта на компьютере: файл, зашифрованный DPAPI (ключ доступен только этому пользователю Windows). */
class DesktopSessionStore(private val secrets: SecretStore) : SessionStore {
    override suspend fun load(): AuthSession? = withContext(Dispatchers.IO) {
        secrets.get(KEY)?.let { runCatching { NovaJson.decodeFromString(AuthSession.serializer(), it) }.getOrNull() }
    }

    override suspend fun save(session: AuthSession?) {
        withContext(Dispatchers.IO) {
            secrets.put(KEY, session?.let { NovaJson.encodeToString(AuthSession.serializer(), it) })
        }
    }

    private companion object { const val KEY = "supabase_session" }
}
