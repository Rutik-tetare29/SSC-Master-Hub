package com.example.focus

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * Full-screen TYPE_APPLICATION_OVERLAY Focus Shield attached directly from FocusBlockerService.
 * Unlike background startActivity(), WindowManager overlays are immune to Android 14-16
 * Background Activity Launch (BAL) restrictions and OEM popup-blocking quirks.
 */
class FocusOverlayController(
  private val context: Context,
  private val onReturnToHub: () -> Unit,
  private val onGoHome: () -> Unit,
  private val onEmergencyUnlock: () -> Unit,
) {
  private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

  private var rootView: View? = null
  private var blockedBadgeView: TextView? = null
  private var subjectView: TextView? = null
  private var timerView: TextView? = null
  private var progressBar: ProgressBar? = null
  private var emergencyBtn: Button? = null
  private var emergencyArmed: Boolean = false
  private var currentBlockedPkg: String? = null

  val isShowing: Boolean
    get() = rootView != null

  fun showOrUpdate(
    blockedPkg: String,
    blockedAppName: String,
    subject: String,
    remainingSec: Int,
    totalSec: Int,
  ): Boolean {
    if (!InstalledAppsProvider.canDrawOverlays(context)) return false
    currentBlockedPkg = blockedPkg

    if (rootView != null) {
      updateContent(blockedAppName, subject, remainingSec, totalSec)
      return true
    }

    emergencyArmed = false
    val view = buildShieldView(blockedAppName, subject, remainingSec, totalSec)
    val layoutType =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
      } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
      }

    val params =
      WindowManager.LayoutParams(
          WindowManager.LayoutParams.MATCH_PARENT,
          WindowManager.LayoutParams.MATCH_PARENT,
          layoutType,
          WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
          PixelFormat.OPAQUE,
        )
        .apply {
          gravity = Gravity.CENTER
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode =
              WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
          }
        }

    return runCatching {
        windowManager.addView(view, params)
        rootView = view
        true
      }
      .getOrElse {
        clearViews()
        false
      }
  }

  fun updateCountdownIfShowing(subject: String, remainingSec: Int, totalSec: Int) {
    if (rootView == null) return
    subjectView?.text = subject.ifBlank { "STUDY SESSION" }.uppercase()
    timerView?.text = FocusBlockerService.formatTimer(remainingSec)
    progressBar?.let { bar ->
      val pct =
        if (totalSec > 0) {
          (((totalSec - remainingSec).toFloat() / totalSec.toFloat()) * 1000f)
            .toInt()
            .coerceIn(0, 1000)
        } else {
          0
        }
      bar.progress = pct
    }
    refreshEmergencyButtonLabel()
  }

  fun hide() {
    val view = rootView ?: return
    runCatching { windowManager.removeViewImmediate(view) }
      .onFailure { runCatching { windowManager.removeView(view) } }
    clearViews()
  }

  private fun clearViews() {
    rootView = null
    blockedBadgeView = null
    subjectView = null
    timerView = null
    progressBar = null
    emergencyBtn = null
    emergencyArmed = false
    currentBlockedPkg = null
  }

  private fun updateContent(
    blockedAppName: String,
    subject: String,
    remainingSec: Int,
    totalSec: Int,
  ) {
    blockedBadgeView?.text = "$blockedAppName is blocked until timer ends"
    updateCountdownIfShowing(subject, remainingSec, totalSec)
  }

  private fun refreshEmergencyButtonLabel() {
    val btn = emergencyBtn ?: return
    val remaining = FocusPrefs.getEmergencyRemainingToday(context)
    if (remaining <= 0) {
      btn.isEnabled = false
      btn.alpha = 0.55f
      btn.text = "Emergency Unlock Used Up Today (0/${FocusPrefs.MAX_DAILY_EMERGENCIES})"
    } else if (emergencyArmed) {
      btn.isEnabled = true
      btn.alpha = 1f
      btn.text = "Tap Again to Unlock for 5 Min ($remaining/${FocusPrefs.MAX_DAILY_EMERGENCIES} left)"
    } else {
      btn.isEnabled = true
      btn.alpha = 1f
      btn.text = "Emergency Unlock · 5 Min ($remaining/${FocusPrefs.MAX_DAILY_EMERGENCIES} left today)"
    }
  }

  private fun buildShieldView(
    blockedAppName: String,
    subject: String,
    remainingSec: Int,
    totalSec: Int,
  ): View {
    val isDark =
      (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES

    val bgColor = if (isDark) Color.parseColor("#101815") else Color.parseColor("#F6F8F7")
    val cardColor = if (isDark) Color.parseColor("#18221E") else Color.parseColor("#FFFFFF")
    val priColor = if (isDark) Color.parseColor("#6FB0A3") else Color.parseColor("#244C43")
    val onPriColor = if (isDark) Color.parseColor("#0E1714") else Color.parseColor("#FFFFFF")
    val textColor = if (isDark) Color.parseColor("#E2ECE7") else Color.parseColor("#26342F")
    val mutedColor = if (isDark) Color.parseColor("#8EA097") else Color.parseColor("#63736B")
    val errBgColor = if (isDark) Color.parseColor("#3B2020") else Color.parseColor("#FBEAEA")
    val errTextColor = if (isDark) Color.parseColor("#F5B5B5") else Color.parseColor("#A63434")
    val warnBgColor = if (isDark) Color.parseColor("#342A17") else Color.parseColor("#FDF4E3")
    val warnTextColor = if (isDark) Color.parseColor("#F2C679") else Color.parseColor("#9A5B13")
    val borderColor = if (isDark) Color.parseColor("#27342F") else Color.parseColor("#DDE6E1")

    val root =
      object : FrameLayout(context) {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
          if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
            onGoHome()
            return true
          }
          return super.dispatchKeyEvent(event)
        }
      }.apply {
        setBackgroundColor(bgColor)
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
      }

    val container =
      LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(24), dp(40), dp(24), dp(32))
      }

    val iconBadge =
      TextView(context).apply {
        text = "FOCUS"
        setTextColor(onPriColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        background =
          GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(999).toFloat()
            setColor(priColor)
          }
        setPadding(dp(18), dp(8), dp(18), dp(8))
      }
    container.addView(iconBadge, wrapParams())

    val title =
      TextView(context).apply {
        text = "Focus Mode Active"
        setTextColor(textColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
      }
    container.addView(title, wrapParams(topMargin = dp(16)))

    val badge =
      TextView(context).apply {
        text = "$blockedAppName is blocked until timer ends"
        setTextColor(errTextColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        background =
          GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(999).toFloat()
            setColor(errBgColor)
          }
        setPadding(dp(16), dp(8), dp(16), dp(8))
      }
    blockedBadgeView = badge
    container.addView(badge, wrapParams(topMargin = dp(10)))

    val timerCard =
      LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(24), dp(22), dp(24), dp(22))
        background =
          GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(20).toFloat()
            setColor(cardColor)
            setStroke(dp(1), borderColor)
          }
      }

    val subjTv =
      TextView(context).apply {
        text = subject.ifBlank { "STUDY SESSION" }.uppercase()
        setTextColor(priColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
      }
    subjectView = subjTv
    timerCard.addView(subjTv, wrapParams())

    val timeTv =
      TextView(context).apply {
        text = FocusBlockerService.formatTimer(remainingSec)
        setTextColor(textColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 52f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        gravity = Gravity.CENTER
      }
    timerView = timeTv
    timerCard.addView(timeTv, wrapParams(topMargin = dp(6)))

    val pbar =
      ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 1000
        progress =
          if (totalSec > 0) {
            (((totalSec - remainingSec).toFloat() / totalSec.toFloat()) * 1000f)
              .toInt()
              .coerceIn(0, 1000)
          } else {
            0
          }
      }
    progressBar = pbar
    timerCard.addView(
      pbar,
      LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(10)).apply {
        topMargin = dp(12)
      },
    )

    val note =
      TextView(context).apply {
        text =
          "Stay locked in on your SSC target. Selected distracting apps stay blocked until your countdown completes."
        setTextColor(mutedColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        gravity = Gravity.CENTER
      }
    timerCard.addView(note, matchWidthParams(topMargin = dp(12)))

    container.addView(timerCard, matchWidthParams(topMargin = dp(20)))

    val hubBtn =
      Button(context).apply {
        text = "Back to SSC Master Hub"
        isAllCaps = false
        setTextColor(onPriColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        typeface = Typeface.DEFAULT_BOLD
        background =
          GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(priColor)
          }
        setPadding(dp(20), dp(14), dp(20), dp(14))
        setOnClickListener { onReturnToHub() }
      }
    container.addView(hubBtn, matchWidthParams(topMargin = dp(20)))

    val homeBtn =
      Button(context).apply {
        text = "Go to Home Screen"
        isAllCaps = false
        setTextColor(textColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        background =
          GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(cardColor)
            setStroke(dp(1), borderColor)
          }
        setPadding(dp(20), dp(13), dp(20), dp(13))
        setOnClickListener { onGoHome() }
      }
    container.addView(homeBtn, matchWidthParams(topMargin = dp(10)))

    val emBtn =
      Button(context).apply {
        isAllCaps = false
        setTextColor(warnTextColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = Typeface.DEFAULT_BOLD
        background =
          GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(warnBgColor)
            setStroke(dp(1), warnTextColor)
          }
        setPadding(dp(16), dp(12), dp(16), dp(12))
        setOnClickListener {
          val rem = FocusPrefs.getEmergencyRemainingToday(context)
          if (rem <= 0) {
            refreshEmergencyButtonLabel()
            return@setOnClickListener
          }
          if (!emergencyArmed) {
            emergencyArmed = true
            refreshEmergencyButtonLabel()
          } else {
            emergencyArmed = false
            onEmergencyUnlock()
          }
        }
      }
    emergencyBtn = emBtn
    refreshEmergencyButtonLabel()
    container.addView(emBtn, matchWidthParams(topMargin = dp(12)))

    val containerParams =
      FrameLayout.LayoutParams(
          FrameLayout.LayoutParams.MATCH_PARENT,
          FrameLayout.LayoutParams.WRAP_CONTENT,
          Gravity.CENTER,
        )
        .apply {
          val maxMargin = dp(16)
          leftMargin = maxMargin
          rightMargin = maxMargin
        }
    root.addView(container, containerParams)
    return root
  }

  private fun dp(value: Int): Int =
    TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        context.resources.displayMetrics,
      )
      .toInt()

  private fun wrapParams(topMargin: Int = 0): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
      )
      .apply { this.topMargin = topMargin }

  private fun matchWidthParams(topMargin: Int = 0): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
      )
      .apply { this.topMargin = topMargin }
}
