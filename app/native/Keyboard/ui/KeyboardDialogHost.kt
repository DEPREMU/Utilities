package com.package.name.keyboard.ui

import android.app.AlertDialog
import android.content.Context
import android.os.Handler
import android.os.IBinder
import android.util.TypedValue
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

class KeyboardDialogHost(
    private val context: Context,
    private val uiHandler: Handler,
    private val getWindowToken: () -> IBinder?,
) {
    val paddingPx: Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        10f,
        context.resources.displayMetrics,
    ).toInt()

    private var activeDialog: AlertDialog? = null

    fun createFormLayout(verticalPaddingMultiplier: Int = 1): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                paddingPx * 2,
                paddingPx * verticalPaddingMultiplier,
                paddingPx * 2,
                paddingPx * verticalPaddingMultiplier,
            )
        }
    }

    fun addSeekBar(
        layout: LinearLayout,
        labelResId: Int,
        initialValue: Int,
        minValue: Int = 0,
        maxValue: Int,
        onChanged: ((Int) -> Unit)? = null,
        onStopTracking: ((Int) -> Unit)? = null,
    ): SeekBar {
        val clampedInitial = initialValue.coerceIn(minValue, maxValue)
        val label = TextView(context).apply {
            text = context.getString(labelResId, clampedInitial)
        }
        val seekBar = SeekBar(context).apply {
            max = (maxValue - minValue).coerceAtLeast(1)
            progress = clampedInitial - minValue
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val value = minValue + progress
                    label.text = context.getString(labelResId, value)
                    onChanged?.invoke(value)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    val value = minValue + (seekBar?.progress ?: 0)
                    onStopTracking?.invoke(value)
                }
            })
        }
        layout.addView(label)
        layout.addView(seekBar)
        return seekBar
    }

    fun addEditText(
        layout: LinearLayout,
        hintResId: Int,
        initialText: String,
    ): EditText {
        return EditText(context).apply {
            hint = context.getString(hintResId)
            setText(initialText)
        }.also { layout.addView(it) }
    }

    fun addCheckBox(
        layout: LinearLayout,
        labelResId: Int,
        checked: Boolean,
        onCheckedChange: ((Boolean) -> Unit)? = null,
    ): CheckBox {
        return CheckBox(context).apply {
            text = context.getString(labelResId)
            isChecked = checked
            if (onCheckedChange != null) {
                setOnCheckedChangeListener { _, isChecked -> onCheckedChange(isChecked) }
            }
        }.also { layout.addView(it) }
    }

    fun showDialog(
        title: String? = null,
        setup: (AlertDialog.Builder) -> Unit,
    ) {
        val windowToken = getWindowToken() ?: return
        uiHandler.post {
            val tokenNow = getWindowToken() ?: windowToken
            dismissActiveDialogInternal()
            val builder = AlertDialog.Builder(context)
            if (title != null) {
                builder.setTitle(title)
            }
            setup(builder)
            val dialog = builder.create()
            dialog.window?.apply {
                setType(WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG)
                attributes?.token = tokenNow
                addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
            }
            dialog.setOnDismissListener {
                if (activeDialog === dialog) {
                    activeDialog = null
                }
            }
            activeDialog = dialog
            dialog.show()
        }
    }

    fun dismissActiveDialog() {
        uiHandler.post {
            dismissActiveDialogInternal()
        }
    }

    private fun dismissActiveDialogInternal() {
        val current = activeDialog ?: return
        activeDialog = null
        runCatching {
            if (current.isShowing) {
                current.dismiss()
            }
        }
    }
}
