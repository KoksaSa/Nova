package ai.nova.core.remote

import ai.nova.core.auth.AuthException
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import kotlinx.coroutines.CancellationException
import java.io.IOException

/**
 * Удаление данных аккаунта из облака по требованию пользователя («удалить синхронизацию»).
 *
 * Строки удаляются не мягко (deleted = true), а совсем: пользователь просит убрать их из базы.
 * Правила доступа и так не дают тронуть чужое, фильтр по user_id — страховка от опечатки.
 */
class CloudWipe(
    private val http: HttpClient,
    private val config: SupabaseConfig,
    private val token: suspend (forceRefresh: Boolean) -> String?,
) {
    suspend fun wipe(userId: String) {
        val t = token(false) ?: throw AuthException.SessionExpired()
        TABLES.forEach { (table, column) ->
            val response = try {
                http.delete("${config.url}/rest/v1/$table") {
                    header("apikey", config.anonKey)
                    header("Authorization", "Bearer $t")
                    header("Prefer", "return=minimal")
                    parameter(column, "eq.$userId")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                throw RemoteException.Offline()
            } catch (e: Exception) {
                throw RemoteException.Offline()
            }
            // Нет таблицы в проекте (старая схема) — не повод прерывать очистку остальных.
            if (response.status.value !in 200..299 && response.status.value != 404) {
                throw RemoteException.Http(response.status.value, "не удалось очистить $table")
            }
        }
    }

    private companion object {
        /** Таблица и колонка владельца: у профиля это первичный ключ id, у остальных — user_id. */
        val TABLES = listOf(
            "notes" to "user_id", "expenses" to "user_id", "tasks" to "user_id",
            "reminders" to "user_id", "memories" to "user_id",
            "conversation_messages" to "user_id", "shopping_items" to "user_id",
            "routines" to "user_id", "profiles" to "id", "account_keys" to "user_id",
        )
    }
}
