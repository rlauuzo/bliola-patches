// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.media

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.widget.LinearLayout
import android.widget.TextView
import app.bliola.extension.discord.settings.Theme
import kotlin.math.roundToInt

private const val DANGER_RED = 0xFFDA373C.toInt()

/** Lets the user choose between Android's Photo Picker ([PickerKind.MEDIA]) and system file picker ([PickerKind.FILES]). */
internal fun showPickerKindChooser(
    activity: Activity,
    theme: Theme,
    title: String = "Add attachments",
    onChoose: (PickerKind) -> Unit
) {
    if (activity.isFinishing || activity.isDestroyed) return
    val dialog = themedCardDialog(activity, theme)
    val context = dialog.context
    fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()

    val root = cardContainer(context, theme, ::dp).apply {
        addView(titleText(context, title, theme), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(dp(20), dp(18), dp(20), dp(10))
        })
        addView(divider(context, theme), MATCH_PARENT, 1)
        addView(
            chooserRow(context, theme, "Photos & videos", "Pick from your gallery", ::dp) {
                dialog.dismiss()
                onChoose(PickerKind.MEDIA)
            },
            MATCH_PARENT,
            WRAP_CONTENT
        )
        addView(divider(context, theme), LinearLayout.LayoutParams(MATCH_PARENT, 1).apply {
            marginStart = dp(20)
        })
        addView(
            chooserRow(context, theme, "Files", "Pick any file from storage", ::dp) {
                dialog.dismiss()
                onChoose(PickerKind.FILES)
            },
            MATCH_PARENT,
            WRAP_CONTENT
        )
    }

    dialog.setContentView(root)
    dialog.show()
}

/** Confirms deleting a message when removing its only attachment would leave it empty. */
internal fun showDeleteMessageConfirmation(
    activity: Activity,
    theme: Theme,
    filename: String? = null,
    onConfirm: () -> Unit
) {
    if (activity.isFinishing || activity.isDestroyed) return
    val dialog = themedCardDialog(activity, theme)
    val context = dialog.context
    fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()

    val bodyText = if (!filename.isNullOrBlank()) {
        "Removing \"$filename\" will delete this message because it has no text or other attachments."
    } else {
        "This is the only attachment on this message and it has no text. Removing it will delete the message."
    }

    val root = cardContainer(context, theme, ::dp).apply {
        addView(titleText(context, "Remove attachment?", theme), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(dp(20), dp(20), dp(20), dp(8))
        })
        addView(TextView(context).apply {
            text = bodyText
            textSize = 14f
            setTextColor(theme.muted.toInt())
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(dp(20), 0, dp(20), dp(20))
        })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPaddingRelative(dp(12), 0, dp(12), dp(12))
            addView(dialogButton(context, "Cancel", theme.text.toInt(), Color.TRANSPARENT, theme.press.toInt(), ::dp) {
                dialog.dismiss()
            })
            addView(dialogButton(context, "Delete Message", Color.WHITE, DANGER_RED, 0x33FFFFFF, ::dp) {
                dialog.dismiss()
                onConfirm()
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginStart = dp(8)
            })
        }, MATCH_PARENT, WRAP_CONTENT)
    }

    dialog.setContentView(root)
    dialog.show()
}

private fun themedCardDialog(activity: Activity, theme: Theme): Dialog =
    Dialog(activity).apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setCancelable(true)
        setCanceledOnTouchOutside(true)
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val width = (activity.resources.displayMetrics.widthPixels * 0.88f).roundToInt()
            setLayout(width, WRAP_CONTENT)
        }
    }

private fun cardContainer(context: android.content.Context, theme: Theme, dp: (Int) -> Int) =
    LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(theme.group.toInt())
            cornerRadius = dp(16).toFloat()
        }
        clipToOutline = true
    }

private fun titleText(context: android.content.Context, title: String, theme: Theme) =
    TextView(context).apply {
        text = title
        textSize = 17f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(theme.text.toInt())
    }

private fun divider(context: android.content.Context, theme: Theme) =
    View(context).apply { setBackgroundColor(theme.divider.toInt()) }

private fun chooserRow(
    context: android.content.Context,
    theme: Theme,
    title: String,
    subtitle: String,
    dp: (Int) -> Int,
    onClick: () -> Unit
) = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    isClickable = true
    isFocusable = true
    setPaddingRelative(dp(20), dp(14), dp(20), dp(14))
    background = RippleDrawable(ColorStateList.valueOf(theme.press.toInt()), null, ColorDrawable(Color.WHITE))
    addView(TextView(context).apply {
        text = title
        textSize = 15f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(theme.text.toInt())
    })
    addView(TextView(context).apply {
        text = subtitle
        textSize = 12.5f
        setTextColor(theme.muted.toInt())
    }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
        topMargin = dp(2)
    })
    setOnClickListener { onClick() }
}

private fun dialogButton(
    context: android.content.Context,
    label: String,
    textColor: Int,
    fillColor: Int,
    rippleColor: Int,
    dp: (Int) -> Int,
    onClick: () -> Unit
) = TextView(context).apply {
    text = label
    textSize = 14f
    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    setTextColor(textColor)
    gravity = Gravity.CENTER
    setPaddingRelative(dp(16), dp(10), dp(16), dp(10))
    val shape = GradientDrawable().apply {
        setColor(fillColor)
        cornerRadius = dp(10).toFloat()
    }
    background = RippleDrawable(ColorStateList.valueOf(rippleColor), shape, shape)
    setOnClickListener { onClick() }
}
