package code.name.monkey.retromusic.downloads

import java.net.URI

/** A validated link to one Telegram message. Private links carry a numeric channel id. */
data class TelegramLink(val channel: String, val messageId: Long, val isPrivate: Boolean) {
    companion object {
        private val HOSTS = setOf("t.me", "www.t.me", "telegram.me", "www.telegram.me")
        private val PRIVATE = Regex("^/c/(\\d+)(?:/\\d+)?/(\\d+)/?$")
        private val PUBLIC = Regex("^/(?:s/)?([A-Za-z][A-Za-z0-9_]{3,31})(?:/\\d+)?/(\\d+)/?$")

        fun parse(text: String): TelegramLink? {
            val uri = runCatching { URI(text.trim()) }.getOrNull() ?: return null
            if (uri.scheme?.lowercase() !in setOf("http", "https")) return null
            if (uri.host?.lowercase() !in HOSTS) return null
            val path = uri.path ?: return null
            val private = PRIVATE.find(path)
            val match = private ?: PUBLIC.find(path) ?: return null
            val id = match.groupValues[2].toLongOrNull()?.takeIf { it > 0 } ?: return null
            return TelegramLink(match.groupValues[1], id, private != null)
        }
    }
}
