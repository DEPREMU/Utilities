package com.package.name.keyboard.engine

import java.util.Locale

internal class EmojiPredictorEngine {
    private val lock = Any()
    private val userFrequency = LinkedHashMap<String, Int>(64, 0.75f, true)

    fun recordEmojiUsage(emoji: String) {
        if (emoji.isBlank()) return
        synchronized(lock) {
            userFrequency[emoji] = (userFrequency[emoji] ?: 0) + 1
            while (userFrequency.size > MAX_USER_FREQUENCY) {
                val iterator = userFrequency.entries.iterator()
                if (!iterator.hasNext()) break
                iterator.next()
                iterator.remove()
            }
        }
    }

    fun predict(contextWord: String?, limit: Int): List<String> {
        if (limit <= 0) return emptyList()
        val base = contextWord?.lowercase(Locale.ROOT)?.let { DICTIONARY[it] }.orEmpty()
        val sortedUser = synchronized(lock) {
            userFrequency.entries
                .sortedByDescending { it.value }
                .map { it.key }
        }

        val out = ArrayList<String>(limit)
        val seen = HashSet<String>(limit * 2)

        for (emoji in base) {
            if (out.size >= limit) break
            if (seen.add(emoji)) out.add(emoji)
        }
        for (emoji in sortedUser) {
            if (out.size >= limit) break
            if (seen.add(emoji)) out.add(emoji)
        }

        return out
    }

    fun clear() {
        synchronized(lock) {
            userFrequency.clear()
        }
    }

    companion object {
        private const val MAX_USER_FREQUENCY = 50
        private const val VARIATION_SELECTOR_16 = '\uFE0F'

        private val DICTIONARY = mapOf(
            "happy" to listOf("\uD83D\uDE0A", "\uD83D\uDE03"),
            "love" to listOf("\u2764\uFE0F", "\uD83D\uDC95", "\uD83D\uDE0D"),
            "hola" to listOf("\uD83D\uDC4B"),
            "hungry" to listOf("\uD83C\uDF54", "\uD83C\uDF5C"),
            "party" to listOf("\uD83C\uDF89", "\uD83E\uDD73"),
        )

        fun extractEmojis(text: String): List<String> {
            if (text.isEmpty()) return emptyList()
            val out = ArrayList<String>()
            var index = 0
            while (index < text.length) {
                val codePoint = text.codePointAt(index)
                val charCount = Character.charCount(codePoint)
                if (Character.getType(codePoint) == Character.OTHER_SYMBOL.toInt()) {
                    var end = index + charCount
                    if (end < text.length && text[end] == VARIATION_SELECTOR_16) {
                        end += 1
                    }
                    out.add(text.substring(index, end))
                    index = end
                } else {
                    index += charCount
                }
            }
            return out
        }
    }
}
