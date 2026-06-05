package io.github.mobdev.data.cache

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import io.github.mobdev.data.api.ChatMessage
import java.io.IOException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.chatCacheDataStore by preferencesDataStore(name = "chat_cache")

class ChatCacheStore(
    private val context: Context,
    private val gson: Gson = Gson()
) {
    suspend fun loadChannels(): List<String> {
        val json = readJson(Keys.CHANNELS) ?: return emptyList()
        return runCatching {
            gson.fromJson<List<String>>(json, stringListType)
        }.getOrDefault(emptyList())
    }

    suspend fun saveChannels(channels: List<String>) {
        writeJson(Keys.CHANNELS, channels)
    }

    suspend fun loadMessages(chat: String): List<ChatMessage> {
        val all = loadAllMessages()
        return all[chat].orEmpty()
    }

    suspend fun loadAllMessages(): Map<String, List<ChatMessage>> {
        val json = readJson(Keys.MESSAGES) ?: return emptyMap()
        return runCatching {
            gson.fromJson<Map<String, List<ChatMessage>>>(json, messagesMapType)
        }.getOrDefault(emptyMap())
    }

    suspend fun saveMessages(chat: String, messages: List<ChatMessage>) {
        val current = loadAllMessages().toMutableMap()
        current[chat] = messages
        writeJson(Keys.MESSAGES, current)
    }

    suspend fun saveAllMessages(messagesByChat: Map<String, List<ChatMessage>>) {
        writeJson(Keys.MESSAGES, messagesByChat)
    }

    suspend fun clear() {
        context.chatCacheDataStore.edit { prefs ->
            prefs.remove(Keys.CHANNELS)
            prefs.remove(Keys.MESSAGES)
        }
    }

    private suspend fun readJson(key: Preferences.Key<String>): String? {
        return context.chatCacheDataStore.data
            .catch { exception ->
                if (exception is IOException) emit(emptyPreferences()) else throw exception
            }
            .map { prefs -> prefs[key] }
            .first()
            ?.takeIf { it.isNotBlank() }
    }

    private suspend fun writeJson(key: Preferences.Key<String>, value: Any) {
        context.chatCacheDataStore.edit { prefs ->
            prefs[key] = gson.toJson(value)
        }
    }

    private object Keys {
        val CHANNELS = stringPreferencesKey("channels")
        val MESSAGES = stringPreferencesKey("messages")
    }

    companion object {
        private val stringListType = object : TypeToken<List<String>>() {}.type
        private val messagesMapType = object : TypeToken<Map<String, List<ChatMessage>>>() {}.type
    }
}
