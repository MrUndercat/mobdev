package io.github.mobdev.data.cache

import io.github.mobdev.data.api.ChatMessage
import io.github.mobdev.data.api.MessageData
import io.github.mobdev.data.api.TextPayload

fun messageKey(message: ChatMessage): String {
    message.id?.let { return "id:$it" }
    val text = message.data.text?.text.orEmpty()
    return "${message.from}|${message.to}|${message.time}|$text"
}

fun mergeMessages(
    existing: List<ChatMessage>,
    incoming: List<ChatMessage>,
    prepend: Boolean = false
): List<ChatMessage> {
    val combined = if (prepend) incoming + existing else existing + incoming
    return combined
        .distinctBy(::messageKey)
        .sortedWith(
            compareBy(
                { it.id?.toLongOrNull() ?: Long.MAX_VALUE },
                { it.time?.toLongOrNull() ?: 0L }
            )
        )
}

fun PendingTextMessage.toChatMessage(): ChatMessage = ChatMessage(
    id = localId(localId),
    from = from,
    to = to,
    data = MessageData(text = TextPayload(text = text)),
    time = createdAt.toString()
)

fun localId(id: String): String = "local-$id"

fun isLocalMessage(message: ChatMessage): Boolean = message.id?.startsWith("local-") == true
