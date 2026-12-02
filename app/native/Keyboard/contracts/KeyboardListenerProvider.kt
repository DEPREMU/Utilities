package com.package.name.keyboard.contracts

import android.view.View
import com.package.name.keyboard.state.ClipboardRepository

interface KeyboardListenerProvider {
    fun getSuggestionClickListener(): View.OnClickListener
    fun getSuggestionLongClickListener(index: Int): View.OnLongClickListener
    fun getCopyClickListener(): View.OnClickListener
    fun getCutClickListener(): View.OnClickListener
    fun getClipboardItemClickListener(item: ClipboardRepository.ClipboardEntry): View.OnClickListener
    fun getClipboardItemLongClickListener(item: ClipboardRepository.ClipboardEntry): View.OnLongClickListener
    fun commitKey(key: String)
}
