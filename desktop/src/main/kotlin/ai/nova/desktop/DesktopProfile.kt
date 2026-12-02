package ai.nova.desktop

import ai.nova.core.ai.AIProviderType
import ai.nova.core.sync.ProfileSync
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.OffsetDateTime

/**
 * Общий профиль аккаунта на компьютере: имя ассистента и основной AI.
 * Формат тот же, что у телефона, — одинаковые значения приезжают на оба устройства.
 * API-ключи в облако не уходят никогда: они лежат зашифрованными только здесь.
 */
class DesktopProfile(private val settings: DesktopSettings) : ProfileSync {

    override suspend fun local(): JsonObject? {
        val v = settings.value
        return buildJsonObject {
            put("assistant_name", v.assistantName)
            put("ai_provider", AIProviderType.fromId(v.aiProvider).id)
            put("ai_model", v.aiModel)
            put("ai_endpoint", v.aiEndpoint)
            put("updated_at", Instant.ofEpochMilli(v.profileUpdatedAt.coerceAtLeast(1)).toString())
        }
    }

    override suspend fun localUpdatedAt(): Instant? =
        settings.value.profileUpdatedAt.takeIf { it > 0 }?.let(Instant::ofEpochMilli)

    override suspend fun isDirty(): Boolean = settings.value.profileDirty

    override suspend fun applyRemote(profile: JsonObject) {
        fun s(key: String) = (profile[key] as? JsonPrimitive)?.contentOrNull
        val updated = s("updated_at")?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() } ?: Instant.now()
        val v = settings.value
        settings.fromServer(
            v.copy(
                assistantName = s("assistant_name")?.takeIf { it.isNotBlank() } ?: v.assistantName,
                aiProvider = (AIProviderType.fromIdOrNull(s("ai_provider")) ?: AIProviderType.fromId(v.aiProvider)).id,
                aiModel = s("ai_model") ?: v.aiModel,
                aiEndpoint = s("ai_endpoint") ?: v.aiEndpoint,
                profileUpdatedAt = updated.toEpochMilli(),
                profileDirty = false,
            ),
        )
    }

    override suspend fun markSynced(updatedAt: Instant) {
        val v = settings.value
        if (v.profileUpdatedAt <= updatedAt.toEpochMilli() && v.profileDirty) settings.fromServer(v.copy(profileDirty = false))
    }
}
