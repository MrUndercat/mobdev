package io.github.mobdev.data.cache

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.pendingMessagesDataStore by preferencesDataStore(name = "pending_messages")

data class PendingTextMessage(
    val localId: String,
    val from: String,
    val to: String,
    val text: String,
    val createdAt: Long
) {
    companion object {
        fun create(from: String, to: String, text: String): PendingTextMessage =
            PendingTextMessage(
                localId = UUID.randomUUID().toString(),
                from = from,
                to = to,
                text = text,
                createdAt = System.currentTimeMillis()
            )
    }
}

class PendingMessageStore(
    private val context: Context,
    private val gson: Gson = Gson()
) {
    suspend fun loadAll(): List<PendingTextMessage> {
        val json = context.pendingMessagesDataStore.data
            .catch { exception ->
                if (exception is IOException) emit(emptyPreferences()) else throw exception
            }
            .map { prefs -> prefs[Keys.QUEUE] }
            .first()
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            gson.fromJson<List<PendingTextMessage>>(
                json,
                object : TypeToken<List<PendingTextMessage>>() {}.type
            )
        }.getOrDefault(emptyList())
    }

    suspend fun enqueue(message: PendingTextMessage) {
        val updated = loadAll() + message
        saveAll(updated)
    }

    suspend fun remove(localId: String) {
        saveAll(loadAll().filterNot { it.localId == localId })
    }

    suspend fun clear() {
        context.pendingMessagesDataStore.edit { prefs ->
            prefs.remove(Keys.QUEUE)
        }
    }

    private suspend fun saveAll(messages: List<PendingTextMessage>) {
        context.pendingMessagesDataStore.edit { prefs ->
            prefs[Keys.QUEUE] = gson.toJson(messages)
        }
    }

    private object Keys {
        val QUEUE = stringPreferencesKey("queue")
    }
}
