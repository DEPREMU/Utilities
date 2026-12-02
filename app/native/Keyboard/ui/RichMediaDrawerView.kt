package com.package.name.keyboard.ui

import android.annotation.SuppressLint
import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.package.name.R
import com.package.name.keyboard.engine.EmojiCatalogEntry
import com.package.name.keyboard.engine.EmojiPredictorEngine
import java.util.Locale
import kotlin.math.roundToInt

@SuppressLint("ViewConstructor")
internal class RichMediaDrawerView(
    context: Context,
    private val themeManager: KeyboardThemeManager,
    private val emojiEngine: EmojiPredictorEngine,
    private val isLearningAllowed: () -> Boolean,
    private val onEmojiSelected: (String) -> Unit,
    private val onCloseDrawer: () -> Unit,
    private val recordUsageOnSelect: Boolean = true,
) : LinearLayout(context) {

    var activeCategory: String = DEFAULT_CATEGORY
        private set
    var searchQuery: String = ""
        private set

    private val closeBtn: Button
    private val searchInput: EditText
    private val categoryScroll: HorizontalScrollView
    private val categoryRow: LinearLayout
    private val skinToneBar: LinearLayout
    private val contentGrid: GridLayout

    init {
        orientation = VERTICAL
        layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setBackgroundColor(themeManager.paletteBackgroundColor)
        setPadding(8, 8, 8, 8)

        val topBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        closeBtn = Button(context).apply {
            text = "ABC"
            isAllCaps = false
            setTextColor(themeManager.paletteTextColor)
            setBackgroundColor(themeManager.paletteCapsNeutralColor)
            setOnClickListener { onCloseDrawer() }
        }
        topBar.addView(closeBtn)

        searchInput = EditText(context).apply {
            hint = context.getString(R.string.media_search_hint)
            setSingleLine(true)
            showSoftInputOnFocus = false
            setTextColor(themeManager.paletteTextColor)
            setHintTextColor(themeManager.paletteTextColor)
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(
                object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        searchQuery = s?.toString().orEmpty()
                        renderContent()
                    }
                },
            )
        }
        topBar.addView(searchInput)
        addView(topBar)

        categoryRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
        }
        categoryScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(categoryRow)
        }
        addView(categoryScroll)

        skinToneBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            visibility = View.GONE
            setPadding(4, 4, 4, 4)
        }
        addView(skinToneBar)

        contentGrid = GridLayout(context).apply {
            columnCount = 7
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val drawerBodyHeightPx = (220f * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(220)
        val contentScroll = ScrollView(context).apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, drawerBodyHeightPx)
            addView(contentGrid)
        }
        addView(contentScroll)

        renderCategories()
        renderContent()
    }

    fun selectCategory(categoryId: String) {
        val normalized = categoryId.trim().lowercase(Locale.ROOT)
        activeCategory = if (normalized in EmojiPredictorEngine.CATEGORIES) normalized else DEFAULT_CATEGORY
        skinToneBar.visibility = View.GONE
        renderCategories()
        renderContent()
    }

    fun setSearchQuery(query: String) {
        searchQuery = query
        if (searchInput.text?.toString() != query) {
            searchInput.setText(query)
            searchInput.setSelection(query.length)
        }
        renderContent()
    }

    fun appendSearchText(text: String) {
        if (text.isEmpty()) return
        setSearchQuery(searchQuery + text)
    }

    fun backspaceSearchText() {
        if (searchQuery.isEmpty()) return
        setSearchQuery(searchQuery.dropLast(1))
    }

    fun refresh() {
        setBackgroundColor(themeManager.paletteBackgroundColor)
        closeBtn.setTextColor(themeManager.paletteTextColor)
        closeBtn.setBackgroundColor(themeManager.paletteCapsNeutralColor)
        searchInput.setTextColor(themeManager.paletteTextColor)
        searchInput.setHintTextColor(themeManager.paletteTextColor)
        renderCategories()
        renderContent()
    }

    internal fun currentDisplayedEmojiEntries(): List<EmojiCatalogEntry> {
        return if (searchQuery.isNotBlank()) {
            emojiEngine.search(searchQuery, MAX_GRID_ITEMS)
        } else {
            emojiEngine.browseCategory(activeCategory, MAX_GRID_ITEMS)
        }
    }

    internal fun triggerEmojiSelection(emoji: String) {
        if (recordUsageOnSelect && isLearningAllowed()) {
            emojiEngine.recordEmojiUsage(emoji, learningAllowed = true)
        }
        onEmojiSelected(emoji)
    }

    internal fun showSkinToneOptionsForEntry(entry: EmojiCatalogEntry): List<String> {
        val variants = emojiEngine.skinToneVariants(entry)
        skinToneBar.removeAllViews()
        if (variants.isEmpty()) {
            skinToneBar.visibility = View.GONE
            return emptyList()
        }
        variants.forEach { variant ->
            val btn = Button(context).apply {
                text = variant.tonedEmoji
                isAllCaps = false
                setTextColor(themeManager.paletteTextColor)
                setBackgroundColor(themeManager.paletteKeyBackgroundColor)
                setOnClickListener {
                    skinToneBar.visibility = View.GONE
                    triggerEmojiSelection(variant.tonedEmoji)
                }
            }
            skinToneBar.addView(btn)
        }
        skinToneBar.visibility = View.VISIBLE
        return variants.map { it.tonedEmoji }
    }

    private fun renderCategories() {
        categoryScroll.visibility = View.VISIBLE
        categoryRow.removeAllViews()
        EmojiPredictorEngine.CATEGORIES.forEach { cat ->
            val btn = Button(context).apply {
                text = cat
                isAllCaps = false
                setBackgroundColor(
                    if (cat == activeCategory) themeManager.paletteAccentColor else themeManager.paletteCapsNeutralColor,
                )
                setTextColor(
                    if (cat == activeCategory) themeManager.paletteCapsStrongTextColor else themeManager.paletteTextColor,
                )
                setOnClickListener { selectCategory(cat) }
            }
            categoryRow.addView(btn)
        }
    }

    private fun renderContent() {
        contentGrid.removeAllViews()
        contentGrid.columnCount = 7
        val entries = currentDisplayedEmojiEntries()
        entries.forEach { entry ->
            val btn = Button(context).apply {
                text = entry.unicode
                isAllCaps = false
                setTextColor(themeManager.paletteTextColor)
                setBackgroundColor(themeManager.paletteKeyBackgroundColor)
                setOnClickListener { triggerEmojiSelection(entry.unicode) }
                setOnLongClickListener {
                    showSkinToneOptionsForEntry(entry)
                    entry.supportsSkinTone
                }
            }
            contentGrid.addView(btn)
        }
    }

    private companion object {
        private const val DEFAULT_CATEGORY = "smileys"
        private const val MAX_GRID_ITEMS = 120
    }
}
