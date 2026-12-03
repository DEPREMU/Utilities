package com.package.name.keyboard.engine

import android.content.res.AssetManager
import java.util.Locale

internal data class EmojiCatalogEntry(
    val unicode: String,
    val category: String,
    val supportsSkinTone: Boolean,
    val keywordsEn: List<String>,
    val keywordsEs: List<String>,
)

internal data class SkinToneVariant(
    val baseEmoji: String,
    val tonedEmoji: String,
    val modifierCodePoint: Int,
)

internal class EmojiPredictorEngine {
    private val lock = Any()
    private val userFrequency = LinkedHashMap<String, Int>(64, 0.75f, true)
    private val catalog = ArrayList<EmojiCatalogEntry>(1024)
    private val catalogByCategory = HashMap<String, MutableList<EmojiCatalogEntry>>(12)
    private val keywordIndex = HashMap<String, MutableList<EmojiCatalogEntry>>(2048)

    fun loadCatalogFromAssets(assets: AssetManager, fileName: String = DEFAULT_CATALOG_FILE): Boolean {
        return runCatching {
            assets.open(fileName).bufferedReader().useLines { lines ->
                loadCatalogFromLines(lines)
            }
            true
        }.getOrDefault(false)
    }

    fun loadCatalogFromLines(lines: Sequence<String>) {
        val loaded = ArrayList<EmojiCatalogEntry>(1800)
        val byCat = HashMap<String, MutableList<EmojiCatalogEntry>>(12)
        val byKeyword = HashMap<String, MutableList<EmojiCatalogEntry>>(2048)

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val cols = line.split('\t')
            if (cols.size < 4) continue
            val emoji = cols[0].trim()
            val category = cols[1].trim().lowercase(Locale.ROOT)
            val supportsSkinTone = cols[2].trim() == "1"
            val enKeywords = cols[3].split(',').map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
            val esKeywords = cols.getOrNull(4)?.split(',')
                ?.map { it.trim().lowercase(Locale.ROOT) }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
            if (emoji.isEmpty() || category.isEmpty()) continue

            val entry = EmojiCatalogEntry(
                unicode = emoji,
                category = category,
                supportsSkinTone = supportsSkinTone,
                keywordsEn = enKeywords,
                keywordsEs = esKeywords,
            )
            loaded.add(entry)
            byCat.getOrPut(category) { ArrayList() }.add(entry)
            for (kw in enKeywords) {
                byKeyword.getOrPut(kw) { ArrayList(8) }.add(entry)
            }
            for (kw in esKeywords) {
                byKeyword.getOrPut(kw) { ArrayList(8) }.add(entry)
            }
        }

        synchronized(lock) {
            catalog.clear()
            catalog.addAll(loaded)
            catalogByCategory.clear()
            catalogByCategory.putAll(byCat)
            keywordIndex.clear()
            keywordIndex.putAll(byKeyword)
        }
    }

    fun catalogSize(): Int = synchronized(lock) { catalog.size }

    fun browseCategory(categoryId: String, limit: Int = 200): List<EmojiCatalogEntry> {
        val key = categoryId.trim().lowercase(Locale.ROOT)
        if (limit <= 0) return emptyList()
        if (key == CATEGORY_RECENTS) {
            return synchronized(lock) {
                userFrequency.entries
                    .sortedByDescending { it.value }
                    .take(limit)
                    .map { (emoji, _) ->
                        catalog.firstOrNull { it.unicode == emoji }
                            ?: EmojiCatalogEntry(
                                unicode = emoji,
                                category = CATEGORY_RECENTS,
                                supportsSkinTone = false,
                                keywordsEn = emptyList(),
                                keywordsEs = emptyList(),
                            )
                    }
            }
        }
        return synchronized(lock) {
            catalogByCategory[key]?.take(limit).orEmpty()
        }
    }

    fun search(query: String, limit: Int = 60): List<EmojiCatalogEntry> {
        val normalized = query.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) {
            return synchronized(lock) { catalog.take(limit) }
        }
        if (limit <= 0) return emptyList()

        return synchronized(lock) {
            val out = ArrayList<EmojiCatalogEntry>(limit)
            val seen = HashSet<String>(limit * 2)

            keywordIndex[normalized]?.forEach { entry ->
                if (out.size < limit && seen.add(entry.unicode)) {
                    out.add(entry)
                }
            }

            if (out.size < limit) {
                for (entry in catalog) {
                    if (out.size >= limit) break
                    if (seen.contains(entry.unicode)) continue
                    val matches =
                        entry.keywordsEn.any { it.contains(normalized) } ||
                            entry.keywordsEs.any { it.contains(normalized) } ||
                            entry.category.contains(normalized)
                    if (matches && seen.add(entry.unicode)) {
                        out.add(entry)
                    }
                }
            }
            out
        }
    }

    fun skinToneVariants(entry: EmojiCatalogEntry): List<SkinToneVariant> {
        if (!entry.supportsSkinTone) return emptyList()
        val base = entry.unicode.replace(VARIATION_SELECTOR_16.toString(), "")
        return SKIN_TONE_MODIFIERS.map { modifier ->
            val modStr = String(Character.toChars(modifier))
            SkinToneVariant(
                baseEmoji = entry.unicode,
                tonedEmoji = base + modStr,
                modifierCodePoint = modifier,
            )
        }
    }

    fun recordEmojiUsage(emoji: String, learningAllowed: Boolean = true) {
        if (!learningAllowed || emoji.isBlank()) return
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
        val lower = contextWord?.lowercase(Locale.ROOT)
        val base = lower?.let { DICTIONARY[it] }.orEmpty()
        val (catalogMatches, sortedUser) = synchronized(lock) {
            val catMatches = if (!lower.isNullOrBlank()) {
                keywordIndex[lower]?.take(limit)?.map { it.unicode }.orEmpty()
            } else {
                emptyList()
            }
            val recents = userFrequency.entries
                .sortedByDescending { it.value }
                .map { it.key }
            catMatches to recents
        }

        val out = ArrayList<String>(limit)
        val seen = HashSet<String>(limit * 2)

        for (emoji in base) {
            if (out.size >= limit) break
            if (seen.add(emoji)) out.add(emoji)
        }
        for (emoji in catalogMatches) {
            if (out.size >= limit) break
            if (seen.add(emoji)) out.add(emoji)
        }
        for (emoji in sortedUser) {
            if (out.size >= limit) break
            if (seen.add(emoji)) out.add(emoji)
        }

        return out
    }

    fun exportFrequencies(): Map<String, Int> {
        return synchronized(lock) {
            LinkedHashMap(userFrequency)
        }
    }

    fun importFrequencies(
        entries: Map<String, Int>,
        replace: Boolean,
        mergeMax: Boolean = false,
    ): Int {
        var count = 0
        synchronized(lock) {
            if (replace) {
                userFrequency.clear()
            }
            for ((emoji, freq) in entries) {
                if (emoji.isBlank() || freq <= 0) continue
                val existing = userFrequency[emoji] ?: 0
                userFrequency[emoji] = when {
                    replace -> freq
                    mergeMax -> maxOf(existing, freq)
                    else -> existing + freq
                }
                count += 1
            }
            while (userFrequency.size > MAX_USER_FREQUENCY) {
                val iterator = userFrequency.entries.iterator()
                if (!iterator.hasNext()) break
                iterator.next()
                iterator.remove()
            }
        }
        return count
    }

    fun clear() {
        synchronized(lock) {
            userFrequency.clear()
        }
    }

    companion object {
        private const val MAX_USER_FREQUENCY = 50
        private const val VARIATION_SELECTOR_16 = '\uFE0F'
        private const val DEFAULT_CATALOG_FILE = "emoji_catalog.tsv"
        const val CATEGORY_RECENTS = "recents"

        val CATEGORIES = listOf(
            CATEGORY_RECENTS,
            "smileys",
            "people",
            "animals",
            "food",
            "travel",
            "activities",
            "objects",
            "symbols",
            "flags",
        )

        val SKIN_TONE_MODIFIERS = intArrayOf(
            0x1F3FB,
            0x1F3FC,
            0x1F3FD,
            0x1F3FE,
            0x1F3FF,
        )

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
                    while (end < text.length) {
                        val nextCp = text.codePointAt(end)
                        val nextLen = Character.charCount(nextCp)
                        val isSkinToneModifier = nextCp in 0x1F3FB..0x1F3FF
                        val isVariationSelector = nextCp == VARIATION_SELECTOR_16.code
                        val isZwj = nextCp == ZERO_WIDTH_JOINER.code
                        if (isSkinToneModifier || isVariationSelector) {
                            end += nextLen
                        } else if (isZwj && end + nextLen < text.length) {
                            val afterZwjCp = text.codePointAt(end + nextLen)
                            end += nextLen + Character.charCount(afterZwjCp)
                        } else {
                            break
                        }
                    }
                    out.add(text.substring(index, end))
                    index = end
                } else {
                    index += charCount
                }
            }
            return out
        }

        private const val ZERO_WIDTH_JOINER = '\u200D'
    }
}
