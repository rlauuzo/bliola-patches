// SPDX-License-Identifier: AGPL-3.0-or-later

package app.bliola.extension.discord.settings

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Process
import android.text.SpannableString
import android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.TypefaceSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.roundToInt
import android.widget.Switch as SwitchView

private const val BLURPLE = 0xFF5865F2.toInt()

/** The full-screen list of [board]'s switches over [activity], in [theme]'s colors. Runs on the main thread. */
internal class Menu(activity: Activity, private val board: SwitchBoard, private val theme: Theme) {
    private val dialog = Dialog(
        activity,
        if (theme.lightBars) android.R.style.Theme_Material_Light_NoActionBar else android.R.style.Theme_Material_NoActionBar
    )
    private val context = dialog.context
    private val restart = iconButton(drawable("ic_bliola_restart"), "Restart Discord") { button ->
        button.isEnabled = false
        button.animate().rotation(120f).setDuration(220).setInterpolator(DecelerateInterpolator()).withEndAction { relaunch() }
    }.apply { visibility = if (board.pendingRestart) View.VISIBLE else View.INVISIBLE }

    // Android 7 to 10 have only the deprecated calls for the system bars.
    @Suppress("DEPRECATION")
    fun show(onDismiss: () -> Unit = {}) {
        dialog.setOnDismissListener { onDismiss() }
        dialog.setContentView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(appBar(), MATCH_PARENT, dp(56))
            addView(ScrollView(context).apply {
                addView(sections(), FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    setMargins(dp(14), dp(4), dp(14), dp(14))
                })
            }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        })
        dialog.window!!.apply {
            setBackgroundDrawable(ColorDrawable(theme.page.toInt()))
            statusBarColor = theme.page.toInt()
            if (!theme.lightBars || Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                navigationBarColor = theme.page.toInt()
            }
            if (theme.lightBars) {
                var flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                }
                decorView.systemUiVisibility = flags
            }
        }
        dialog.show()
    }

    private fun appBar() = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPaddingRelative(dp(4), 0, dp(6), 0)
        addView(iconButton(upArrow(), "Back") { dialog.dismiss() }, dp(48), dp(48))
        addView(TextView(context).apply {
            text = "Bliola"
            textSize = 18f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(theme.text.toInt())
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(4) })
        addView(restart, dp(48), dp(48))
    }

    /** Call it when a restart switch changes. The restart button shows while a feature waits, and turns once each time. */
    private fun showRestart() {
        if (!restart.isEnabled) return
        restart.visibility = if (board.pendingRestart) View.VISIBLE else View.INVISIBLE
        if (board.pendingRestart) {
            restart.rotation = -180f
            restart.animate().rotation(0f).setDuration(260).setInterpolator(PathInterpolator(0.2f, 0.8f, 0.2f, 1f))
        }
    }

    private fun relaunch() {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)!!
        context.startActivity(Intent.makeRestartActivityTask(launch.component))
        Process.killProcess(Process.myPid())
    }

    private fun drawable(name: String): Drawable {
        // Clone app renames only the manifest's package, so the resources can keep Discord's.
        val resources = context.resources
        val id = resources.getIdentifier(name, "drawable", resources.getResourcePackageName(context.applicationInfo.icon))
        return context.getDrawable(id)!!
    }

    private fun upArrow(): Drawable {
        val attributes = context.obtainStyledAttributes(intArrayOf(android.R.attr.homeAsUpIndicator))
        return attributes.getDrawable(0)!!.also { attributes.recycle() }
    }

    private fun iconButton(icon: Drawable, label: String, onClick: (View) -> Unit) = ImageButton(context).apply {
        setImageDrawable(icon)
        imageTintList = ColorStateList.valueOf(theme.text.toInt())
        background = RippleDrawable(ColorStateList.valueOf(theme.press.toInt()), null, null)
        contentDescription = label
        setOnClickListener { onClick(it) }
    }

    private fun sections() = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        board.groups.forEachIndexed { index, group ->
            addView(sectionTitle(group.name), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(if (index == 0) 4 else 18)
                bottomMargin = dp(8)
                marginStart = dp(16)
            })
            addView(groupCard(group.switches), MATCH_PARENT, WRAP_CONTENT)
        }
    }

    private fun sectionTitle(title: String) = TextView(context).apply {
        text = title
        textSize = 13f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(theme.muted.toInt())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            isAccessibilityHeading = true
        }
    }

    private fun groupCard(switches: List<Switch>) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(theme.group.toInt())
            cornerRadius = dp(14).toFloat()
        }
        clipToOutline = true
        switches.forEachIndexed { index, switch ->
            if (index > 0) {
                addView(View(context).apply { setBackgroundColor(theme.divider.toInt()) }, LinearLayout.LayoutParams(MATCH_PARENT, 1).apply {
                    marginStart = dp(16)
                })
            }
            addView(row(switch), MATCH_PARENT, WRAP_CONTENT)
        }
    }

    private fun row(switch: Switch) = SwitchView(context).apply {
        val reason = switch.unavailableReason()
        val description = when {
            reason != null -> reason
            switch.applies == Applies.AFTER_RESTART -> "${switch.description} After restart."
            else -> switch.description
        }
        text = SpannableString("${switch.label}\n$description").apply {
            val start = switch.label.length + 1
            setSpan(TypefaceSpan("sans-serif-medium"), 0, switch.label.length, SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(RelativeSizeSpan(12.5f / 15), start, length, SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(theme.muted.toInt()), start, length, SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        textSize = 15f
        setTextColor(theme.text.toInt())
        minHeight = dp(60)
        setPaddingRelative(dp(16), dp(10), dp(16), dp(10))
        switchPadding = dp(14)
        showText = false
        thumbDrawable = InsetDrawable(GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
            setSize(dp(20), dp(20))
        }, 0, dp(2), 0, dp(2))
        // The track's padding keeps the thumb off its ends.
        trackDrawable = LayerDrawable(arrayOf(StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), pill(BLURPLE))
            addState(intArrayOf(), pill(theme.switchOff.toInt()))
        })).apply { setPadding(dp(2), 0, dp(2), 0) }
        background = RippleDrawable(ColorStateList.valueOf(theme.press.toInt()), null, ColorDrawable(Color.WHITE))
        if (reason != null) {
            isEnabled = false
            isChecked = true
            alpha = 0.45f
        } else {
            isChecked = switch.saved
            setOnCheckedChangeListener { _, on ->
                board.set(switch, on)
                if (switch.applies == Applies.AFTER_RESTART) showRestart()
            }
        }
    }

    private fun pill(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(12).toFloat()
        setSize(dp(44), dp(24))
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()
}
