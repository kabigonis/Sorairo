package com.kabigonis.sorairo

import android.app.Activity
import android.app.AlarmManager
import android.content.Context
import android.util.DisplayMetrics
import android.media.projection.MediaProjectionManager
import android.app.Dialog
import android.app.PendingIntent
import android.app.NotificationManager
import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import java.lang.ref.WeakReference
import java.util.WeakHashMap

private val actionTrayItems = WeakHashMap<MainActivity, LinkedHashMap<OmarchyGlyph, TrayItem>>()
private val actionTrayCollapseCallbacks = WeakHashMap<MainActivity, Runnable>()
private val actionTooltipWindows = WeakHashMap<MainActivity, PopupWindow>()
private val actionTooltipCallbacks = WeakHashMap<MainActivity, Runnable>()
private val actionTrayExpanded = WeakHashMap<MainActivity, Boolean>()
private val actionTrayRows = WeakHashMap<MainActivity, LinearLayout>()
/**
 * Length (dp) of the free tap zone beside the sudo glyph that opens or folds the tray options: as long as all
 * seven icons side by side (7 x 22 dp), so it is as easy to hit as the options themselves.
 */
internal const val TRAY_TAP_ZONE_DP = 154

private val actionTrayGrowLeft = WeakHashMap<MainActivity, Boolean>()

/**
 * One glyph in the tray. [progress] runs 0 (hidden, zero width) to 1 (fully shown) and drives width,
 * alpha, slide and scale together, so an item can never be left half-faded: whatever interrupts an
 * animation, the next change simply continues from the current progress.
 */
private class TrayItem(
    val glyph: OmarchyGlyph,
    val hit: android.widget.FrameLayout,
    private val fullWidth: Int,
    private val slide: Float,
    private val crossSize: Int
) {
    /** True while the tray is a vertical column (bar docked left or right): items grow in height, not width. */
    var vertical = false
    var progress = 0f
        private set
    var shown = false
        private set
    private var anim: ValueAnimator? = null

    private fun apply() {
        val s = (fullWidth * progress).toInt()
        val w = if (vertical) crossSize else s
        val h = if (vertical) s else crossSize
        val lp = hit.layoutParams
        if (lp != null && (lp.width != w || lp.height != h)) {
            lp.width = w
            lp.height = h
            hit.layoutParams = lp
        }
        hit.alpha = progress
        hit.translationX = if (vertical) (1f - progress) * slide else 0f
        hit.translationY = if (vertical) 0f else (1f - progress) * slide
        val sc = 0.88f + 0.12f * progress
        hit.scaleX = sc
        hit.scaleY = sc
        hit.visibility = if (progress <= 0f && !shown) View.GONE else View.VISIBLE
    }

    /** Re-applies the current size after the tray changed orientation. */
    fun relayout() = apply()

    fun snap(show: Boolean) {
        anim?.cancel()
        shown = show
        progress = if (show) 1f else 0f
        apply()
    }

    fun animateTo(show: Boolean, delayMs: Long) {
        if (shown == show) return
        shown = show
        anim?.cancel()
        val from = progress
        val to = if (show) 1f else 0f
        if (from == to) {
            apply()
            return
        }
        hit.visibility = View.VISIBLE
        anim = ValueAnimator.ofFloat(from, to).apply {
            duration = (230f * kotlin.math.abs(to - from)).toLong().coerceAtLeast(70L)
            startDelay = delayMs
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener {
                progress = it.animatedValue as Float
                apply()
            }
            start()
        }
    }
}

/**
 * The tray sits just left of the clock. Collapsed, it shows the sudo glyph plus any option that is
 * switched on; tapping the free space beside it slides the other options out (tap again to fold them away).
 */
internal fun MainActivity.createOmarchyActionTray(): View {
    val p = pal
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        // Free space beside the glyphs: tapping it opens/folds the options. It sits on the outer side
        // (setOmarchyTrayGrowLeft moves it when the tray changes sides).
        setPadding(dp(TRAY_TAP_ZONE_DP), 0, 0, 0)
        isClickable = true
        setOnClickListener { toggleOmarchyActionTray() }
        setOnHoverListener { _, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_HOVER_ENTER,
                android.view.MotionEvent.ACTION_HOVER_MOVE -> revealOmarchyActionTray()
                android.view.MotionEvent.ACTION_HOVER_EXIT -> scheduleOmarchyActionTrayCollapse(900L)
            }
            false
        }
    }
    val items = linkedMapOf<OmarchyGlyph, TrayItem>()

    fun add(glyph: OmarchyGlyph, label: () -> String, action: () -> Unit) {
        val icon = OmarchyActionIconView(this, glyph, p.cDim, p.cBlue, p.cAnsi[1])
        val hit = android.widget.FrameLayout(this).apply {
            isClickable = true
            isFocusable = true
            contentDescription = label()
            addView(icon, android.widget.FrameLayout.LayoutParams(dp(14), dp(16), Gravity.CENTER))
        }
        val item = TrayItem(glyph, hit, dp(22), dp(4).toFloat(), dp(30))
        hit.setOnClickListener {
            if (item.progress < 0.6f) return@setOnClickListener
            icon.animate().cancel()
            icon.animate().scaleX(1.18f).scaleY(1.18f).setDuration(85L)
                .withEndAction { icon.animate().scaleX(1f).scaleY(1f).setDuration(110L).start() }.start()
            action()
            // stay open a little longer so several options can be switched in a row
            scheduleOmarchyActionTrayCollapse(3200L)
        }
        items[glyph] = item
        row.addView(hit, LinearLayout.LayoutParams(0, dp(30)))
    }

    // First in the list = the last option to slide out, at the far end from sudo. Never behind sudo: it only
    // touches Sorairo's own bar, and it must always be possible to unlock again.
    add(OmarchyGlyph.BAR_LOCK, {
        if (barLocked()) "Unlock Bar Position & Elements" else "Lock Bar Position & Elements"
    }) {
        val on = !barLocked()
        setBarLocked(on)
        sorairoToast(this, if (on) "Bar locked" else "Bar unlocked", Toast.LENGTH_SHORT)
    }
    add(OmarchyGlyph.RECORD, {
        if (ScreenRecordService.recording) "Stop Screen Recording" else "Start Screen Recording"
    }) { toggleScreenRecording() }
    add(OmarchyGlyph.HAND, { "Set Reminder" }) { showReminderInput() }
    add(OmarchyGlyph.NIGHT_LIGHT, { if (isNightLightEnabled()) "Day Light" else "Night Light" }) { toggleNightLight() }
    add(OmarchyGlyph.MUTED_BELL, { "Silence Notifications" }) { toggleDoNotDisturb() }
    add(OmarchyGlyph.COFFEE, {
        if (prefs.getBoolean("tray_stay_awake", false)) "Allow Idle Lock & Screensaver" else "Stay Awake"
    }) { toggleStayAwake() }
    add(OmarchyGlyph.SUDO, {
        when {
            sudoPasswordless() -> "Disable Passwordless Sudo"
            sudoActive() -> "Sudo is unlocked"
            else -> "Unlock Sudo"
        }
    }) { showSudoPanel() }

    actionTrayItems[this] = items
    actionTrayRows[this] = row
    actionTrayGrowLeft[this] = true
    actionTrayExpanded[this] = false
    restyleOmarchyActionTray()
    ScreenRecordService.listener = WeakReference(this)
    refreshOmarchyActionTray(animated = false)
    return row
}

/**
 * Chooses which way the tray opens. Growing left: the sudo glyph is the right-most item and the options
 * appear to its left. Growing right: the row is mirrored (sudo first, options to its right). The free tap
 * zone always sits on the outer, open side.
 */
internal fun MainActivity.setOmarchyTrayGrowLeft(growLeft: Boolean) {
    val row = actionTrayRows[this] ?: return
    val items = actionTrayItems[this] ?: return
    actionTrayGrowLeft[this] = growLeft
    row.removeAllViews()
    val ordered = if (growLeft) items.values.toList() else items.values.toList().asReversed()
    ordered.forEach { row.addView(it.hit) }
    val extra = dp(TRAY_TAP_ZONE_DP)
    if (row.orientation == LinearLayout.VERTICAL) {
        row.setPadding(0, if (growLeft) extra else 0, 0, if (growLeft) 0 else extra)
    } else {
        row.setPadding(if (growLeft) extra else 0, 0, if (growLeft) 0 else extra, 0)
    }
}

/** Lays the tray out as a column (bar docked left or right) or a row (top or bottom). */
internal fun MainActivity.setOmarchyTrayVertical(vertical: Boolean) {
    val row = actionTrayRows[this] ?: return
    val items = actionTrayItems[this] ?: return
    row.orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
    row.gravity = if (vertical) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
    items.values.forEach { it.vertical = vertical }
    setOmarchyTrayGrowLeft(actionTrayGrowLeft[this] != false)
    items.values.forEach { it.relayout() }
}

internal fun MainActivity.revealOmarchyActionTray() {
    actionTrayExpanded[this] = true
    refreshOmarchyActionTray()
    scheduleOmarchyActionTrayCollapse(5000L)
}

/** Tap on the free space beside the glyphs: open the tray, or fold it away if it is already open. */
internal fun MainActivity.toggleOmarchyActionTray() {
    if (actionTrayExpanded[this] == true) {
        actionTrayCollapseCallbacks[this]?.let { handler.removeCallbacks(it) }
        actionTrayExpanded[this] = false
        refreshOmarchyActionTray()
    } else {
        revealOmarchyActionTray()
    }
}

internal fun MainActivity.scheduleOmarchyActionTrayCollapse(delay: Long) {
    actionTrayCollapseCallbacks[this]?.let { handler.removeCallbacks(it) }
    val callback = Runnable {
        actionTrayExpanded[this] = false
        refreshOmarchyActionTray()
    }
    actionTrayCollapseCallbacks[this] = callback
    handler.postDelayed(callback, delay)
}

/**
 * Brings the tray in line with the current state. Safe to call as often as you like (the clock tick
 * does, every second): an item is only animated when it actually has to appear or disappear.
 */
internal fun MainActivity.refreshOmarchyActionTray(animated: Boolean = true) {
    val items = actionTrayItems[this] ?: return
    val expanded = actionTrayExpanded[this] == true
    val awake = prefs.getBoolean("tray_stay_awake", false)
    val dnd = isDoNotDisturbEnabled()
    val night = isNightLightEnabled()
    val recording = ScreenRecordService.recording
    val reminding = reminderRemainingMs() > 0L
    val sudoOn = sudoActive()
    val visible = mapOf(
        // Only while the tray is open: unlike the other options it never pins itself to the bar when it is on.
        OmarchyGlyph.BAR_LOCK to expanded,
        OmarchyGlyph.RECORD to (expanded || recording),
        OmarchyGlyph.HAND to (expanded || reminding),
        OmarchyGlyph.NIGHT_LIGHT to (expanded || night),
        OmarchyGlyph.MUTED_BELL to (expanded || dnd),
        OmarchyGlyph.COFFEE to (expanded || awake),
        OmarchyGlyph.SUDO to true
    )
    items.values.forEachIndexed { index, item ->
        val show = visible[item.glyph] == true
        if (!animated) {
            item.snap(show)
        } else if (item.shown != show) {
            // the options nearest the sudo glyph arrive first
            val order = if (actionTrayGrowLeft[this] != false) items.size - index - 1 else index
            item.animateTo(show, if (show && expanded) order * 26L else 0L)
        }
        val icon = item.hit.getChildAt(0) as? OmarchyActionIconView
        when (item.glyph) {
            OmarchyGlyph.COFFEE -> icon?.active = awake
            OmarchyGlyph.MUTED_BELL -> icon?.active = dnd
            OmarchyGlyph.NIGHT_LIGHT -> icon?.active = night
            OmarchyGlyph.RECORD -> icon?.active = recording
            OmarchyGlyph.HAND -> icon?.active = reminding
            OmarchyGlyph.SUDO -> icon?.active = sudoOn
            OmarchyGlyph.BAR_LOCK -> icon?.active = barLocked()
            else -> Unit
        }
    }
}

private fun MainActivity.showOmarchyTooltip(anchor: View, label: String) {
    actionTooltipCallbacks[this]?.let { handler.removeCallbacks(it) }
    actionTooltipWindows[this]?.let { if (it.isShowing) it.dismiss() }
    val p = pal
    val text = TextView(this).apply {
        this.text = label
        textSize = 11f * uiScale
        typeface = Typeface.create("monospace", Typeface.NORMAL)
        setTextColor(p.cFg)
        setPadding(dp(9), dp(5), dp(9), dp(5))
        background = GradientDrawable().apply {
            setColor(p.cBg or (0xFF shl 24))
            setStroke(dp(1), p.cDim)
            cornerRadius = 0f
        }
    }
    val popup = PopupWindow(text, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false).apply {
        isTouchable = false
        isFocusable = false
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        elevation = 0f
    }
    actionTooltipWindows[this] = popup
    popup.showAsDropDown(anchor, 0, dp(3), Gravity.CENTER_HORIZONTAL)
    text.alpha = 0f
    text.translationY = -dp(3).toFloat()
    text.animate().alpha(1f).translationY(0f).setDuration(120L).start()
    val callback = Runnable {
        text.animate().alpha(0f).translationY(-dp(2).toFloat()).setDuration(180L)
            .withEndAction { if (popup.isShowing) popup.dismiss() }
            .start()
    }
    actionTooltipCallbacks[this] = callback
    handler.postDelayed(callback, 1450L)
}

internal fun MainActivity.applyTrayStayAwake() {
    // Universal mode: Android's global screen timeout applies across all apps.
    if (!prefs.getBoolean("tray_stay_awake", false) || !Settings.System.canWrite(this)) return
    try {
        Settings.System.putInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, Int.MAX_VALUE)
    } catch (_: Exception) {
        sorairoToast(this, "Couldn't apply the system-wide screen timeout.", Toast.LENGTH_LONG)
    }
}

internal fun MainActivity.isStayAwakeOn(): Boolean =
    prefs.getBoolean("tray_stay_awake", false)

internal fun MainActivity.setStayAwake(on: Boolean) {
    if (!Settings.System.canWrite(this)) {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                data = android.net.Uri.parse("package:$packageName")
            })
            sorairoToast(this, "Allow Modify system settings, then tap Stay Awake again.", Toast.LENGTH_LONG)
        } catch (_: Exception) {
            sorairoToast(this, "Allow Sorairo to modify system settings.", Toast.LENGTH_LONG)
        }
        return
    }
    try {
        if (on) {
            val current = Settings.System.getInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 30_000)
            if (current != Int.MAX_VALUE) prefs.edit().putInt("tray_previous_screen_timeout", current).apply()
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, Int.MAX_VALUE)
        } else {
            val previous = prefs.getInt("tray_previous_screen_timeout", 30_000)
                .let { if (it <= 0 || it == Int.MAX_VALUE) 30_000 else it }
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, previous)
            prefs.edit().remove("tray_previous_screen_timeout").apply()
        }
        prefs.edit().putBoolean("tray_stay_awake", on).apply()
    } catch (_: Exception) {
        sorairoToast(this, "Android couldn't change the system screen timeout.", Toast.LENGTH_LONG)
    }
    applyTrayStayAwake()
    refreshOmarchyActionTray()
}

private fun MainActivity.toggleStayAwake() {
    val next = !isStayAwakeOn()
    sudoIf(Settings.System.canWrite(this), "Change the system screen timeout") {
        setStayAwake(next)
    }
}

internal fun MainActivity.isDoNotDisturbEnabled(): Boolean {
    if (Build.VERSION.SDK_INT < 23) return false
    return try {
        val nm = getSystemService(android.content.Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.isNotificationPolicyAccessGranted &&
            nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
    } catch (_: Exception) { false }
}

internal fun MainActivity.setDoNotDisturb(on: Boolean) {
    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    if (!nm.isNotificationPolicyAccessGranted) {
        try { startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
        catch (_: Exception) { }
        sorairoToast(this, "Allow Sorairo to manage Do Not Disturb, then tap again", Toast.LENGTH_LONG)
        return
    }
    try {
        if (on) {
            var allowedCategories =
                NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS or
                    NotificationManager.Policy.PRIORITY_CATEGORY_MEDIA
            if (Build.VERSION.SDK_INT >= 28) {
                allowedCategories = allowedCategories or NotificationManager.Policy.PRIORITY_CATEGORY_SYSTEM
            }
            val senders = NotificationManager.Policy.PRIORITY_SENDERS_ANY
            nm.notificationPolicy = if (Build.VERSION.SDK_INT >= 28) {
                val current = nm.notificationPolicy
                NotificationManager.Policy(allowedCategories, senders, senders, current.suppressedVisualEffects)
            } else {
                @Suppress("DEPRECATION")
                NotificationManager.Policy(allowedCategories, senders, senders)
            }
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        } else {
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
        }
        refreshOmarchyActionTray()
    } catch (_: SecurityException) {
        sorairoToast(this, "Do Not Disturb access was not granted", Toast.LENGTH_SHORT)
    }
}

private fun MainActivity.toggleDoNotDisturb() {
    setDoNotDisturb(!isDoNotDisturbEnabled())
}

internal fun MainActivity.isNightLightEnabled(): Boolean = try {
    Settings.Secure.getInt(contentResolver, "night_display_activated", 0) == 1
} catch (_: Exception) { false }

internal fun MainActivity.setNightLight(on: Boolean): Boolean {
    if (hasSecureSettings()) {
        try {
            if (Settings.Secure.putInt(contentResolver, "night_display_activated", if (on) 1 else 0)) {
                refreshOmarchyActionTray()
                return true
            }
        } catch (_: Exception) { }
    }
    try {
        startActivity(Intent(Settings.ACTION_NIGHT_DISPLAY_SETTINGS))
    } catch (_: Exception) {
        try { startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS)) } catch (_: Exception) { }
    }
    sorairoToast(
        this,
        "Switch Night Light in Android settings. Direct switching needs the optional secure-settings grant.",
        Toast.LENGTH_LONG
    )
    return false
}

private fun MainActivity.toggleNightLight() {
    sudoIf(hasSecureSettings(), "Switch Night Light") {
        setNightLight(!isNightLightEnabled())
    }
}

private const val KEY_TRAY_REMINDER_AT = "reminder_at"
private const val TRAY_REMINDER_REQUEST = 8801

private fun MainActivity.trayReminderIntent(): PendingIntent = PendingIntent.getBroadcast(
    this,
    TRAY_REMINDER_REQUEST,
    Intent(this, ReminderReceiver::class.java).apply { action = ReminderReceiver.ACTION_FIRE },
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
)

internal fun MainActivity.reminderRemainingMs(): Long =
    (prefs.getLong(KEY_TRAY_REMINDER_AT, 0L) - System.currentTimeMillis()).coerceAtLeast(0L)

internal fun MainActivity.cancelReminder() {
    (getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(trayReminderIntent())
    prefs.edit().remove(KEY_TRAY_REMINDER_AT).apply()
    refreshOmarchyActionTray()
}

internal fun MainActivity.scheduleReminder(minutes: Int): Boolean {
    if (minutes !in 1..1440) {
        sorairoToast(this, "Enter 1–1440 minutes", Toast.LENGTH_SHORT)
        return false
    }
    if (Build.VERSION.SDK_INT >= 33 &&
        checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
    ) {
        sorairoToast(this, "Allow notifications, then set the reminder again.", Toast.LENGTH_LONG)
        requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 743)
        return false
    }
    val alarm = getSystemService(Context.ALARM_SERVICE) as AlarmManager
    if (Build.VERSION.SDK_INT >= 31 && !alarm.canScheduleExactAlarms()) {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                android.net.Uri.parse("package:$packageName")))
            sorairoToast(this, "Allow Sorairo to set exact alarms, then set the reminder again.", Toast.LENGTH_LONG)
        } catch (_: Exception) {
            sorairoToast(this, "Enable Alarms & reminders access for Sorairo in Settings.", Toast.LENGTH_LONG)
        }
        return false
    }
    val triggerAt = System.currentTimeMillis() + minutes * 60_000L
    return try {
        if (Build.VERSION.SDK_INT >= 23) {
            alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, trayReminderIntent())
        } else {
            @Suppress("DEPRECATION")
            alarm.setExact(AlarmManager.RTC_WAKEUP, triggerAt, trayReminderIntent())
        }
        prefs.edit().putLong(KEY_TRAY_REMINDER_AT, triggerAt).apply()
        refreshOmarchyActionTray()
        sorairoToast(this, "Reminder set for $minutes minute(s).", Toast.LENGTH_SHORT)
        true
    } catch (_: SecurityException) {
        sorairoToast(this, "Exact alarm access is required for accurate reminders.", Toast.LENGTH_LONG)
        false
    }
}

private fun MainActivity.showReminderInput() {
    val p = pal
    val root = trayDialogRoot(p.cBg, p.cBlue).apply {
        addView(txt(13f, p.cDim, "Remind in minutes..."))
        val input = EditText(this@showReminderInput).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText("1")
            setSelection(text.length)
            textSize = 14f * uiScale
            typeface = Typeface.create("monospace", Typeface.NORMAL)
            setTextColor(p.cFg)
            setHintTextColor(p.cDim)
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                setStroke(dp(1), p.cDim)
            }
            setPadding(dp(10), dp(9), dp(10), dp(9))
        }
        addView(input, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        addView(trayDialogActions(
            "CANCEL" to { activeDialog?.dismiss() },
            "SET" to {
                val minutes = input.text.toString().toIntOrNull()?.takeIf { it in 1..1440 }
                if (minutes == null) {
                    sorairoToast(this@showReminderInput, "Enter 1–1440 minutes", Toast.LENGTH_SHORT)
                } else if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                ) {
                    sorairoToast(this@showReminderInput, "Allow notifications, then tap SET again.", Toast.LENGTH_LONG)
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 743)
                } else {
                    val alarmManager = getSystemService(android.content.Context.ALARM_SERVICE) as AlarmManager
                    if (Build.VERSION.SDK_INT >= 31 && !alarmManager.canScheduleExactAlarms()) {
                        try {
                            startActivity(Intent(
                                Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                android.net.Uri.parse("package:$packageName")
                            ))
                            sorairoToast(
                                this@showReminderInput,
                                "Allow Sorairo to set exact alarms, then return and tap Set again.",
                                Toast.LENGTH_LONG
                            )
                        } catch (_: Exception) {
                            sorairoToast(this@showReminderInput, "Enable Alarms & reminders access for Sorairo in Settings.", Toast.LENGTH_LONG)
                        }
                    } else {
                        val fireIntent = Intent(this@showReminderInput, ReminderReceiver::class.java).apply {
                            action = ReminderReceiver.ACTION_FIRE
                        }
                        val pending = PendingIntent.getBroadcast(
                            this@showReminderInput,
                            8801,
                            fireIntent,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                        val triggerAt = System.currentTimeMillis() + minutes * 60_000L
                        try {
                            if (Build.VERSION.SDK_INT >= 23) {
                                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
                            } else {
                                @Suppress("DEPRECATION")
                                alarmManager.setExact(AlarmManager.RTC_WAKEUP, triggerAt, pending)
                            }
                            prefs.edit().putLong(KEY_TRAY_REMINDER_AT, triggerAt).apply()
                            refreshOmarchyActionTray()
                            sorairoToast(this@showReminderInput, "Reminder set for $minutes minute(s).", Toast.LENGTH_SHORT)
                            activeDialog?.dismiss()
                        } catch (_: SecurityException) {
                            sorairoToast(this@showReminderInput, "Exact alarm access is required for accurate reminders.", Toast.LENGTH_LONG)
                        }
                    }
                }
            }
        ))
    }
    showTrayDialog(root, 400)
}

private var MainActivity.activeDialog: Dialog?
    get() = trayDialogs[this]
    set(value) { trayDialogs[this] = value }
private val trayDialogs = WeakHashMap<MainActivity, Dialog>()

internal fun MainActivity.dismissTrayDialog() {
    activeDialog?.dismiss()
}

internal fun MainActivity.trayDialogRoot(bg: Int, border: Int): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(16), dp(18), dp(14))
        background = GradientDrawable().apply { setColor(bg or (0xFF shl 24)); setStroke(dp(1), border); cornerRadius = 0f }
    }

private val TRAY_PRIMARY_ACTIONS = setOf("SET", "CLOSE", "UNLOCK", "KEEP UNLOCKED")

internal fun MainActivity.trayDialogActions(vararg actions: Pair<String, () -> Unit>): View =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
        setPadding(0, dp(12), 0, 0)
        actions.forEach { (label, callback) ->
            addView(txt(12f, if (label in TRAY_PRIMARY_ACTIONS) pal.cBlue else pal.cDim, label).apply {
                setPadding(dp(12), dp(9), dp(4), dp(6))
                setOnClickListener { callback() }
            })
        }
    }

internal fun MainActivity.showTrayDialog(root: View, maxWidthDp: Int) {
    activeDialog?.dismiss()
    val dialog = Dialog(this)
    activeDialog = dialog
    dialog.setContentView(root)
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        attributes = attributes.apply { dimAmount = 0.32f }
        setLayout(minOf(resources.displayMetrics.widthPixels - dp(32), dp(maxWidthDp)), ViewGroup.LayoutParams.WRAP_CONTENT)
        setGravity(Gravity.CENTER)
    }
    dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
    dialog.show()
    dialog.window?.setLayout(minOf(resources.displayMetrics.widthPixels - dp(32), dp(maxWidthDp)), ViewGroup.LayoutParams.WRAP_CONTENT)
}

private fun MainActivity.showScreenRecordingMenu() {
    val p = pal
    val root = trayDialogRoot(p.cBg, p.cBlue)
    root.addView(txt(13f, p.cBlue, "Screen Recording"))
    root.addView(txt(
        12f,
        p.cFg,
        "To record your screen, swipe down twice from the top to open Quick Settings, then tap Screen record. Choose whether to include device audio or microphone audio, then confirm Start."
    ).apply { setPadding(0, dp(9), 0, dp(14)) })
    root.addView(trayDialogActions("CLOSE" to { activeDialog?.dismiss() }))
    showTrayDialog(root, 480)
}

internal fun MainActivity.toggleScreenRecording() {
    if (ScreenRecordService.recording) stopScreenRecording() else startScreenRecording()
}

internal fun MainActivity.startScreenRecording() {
    if (ScreenRecordService.recording) return
    try {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        screenCaptureRequest.launch(manager.createScreenCaptureIntent())
    } catch (_: Exception) {
        sorairoToast(this, "This device can't start a screen recording", Toast.LENGTH_LONG)
    }
}

internal fun MainActivity.stopScreenRecording() {
    try {
        startService(Intent(this, ScreenRecordService::class.java).setAction(ScreenRecordService.ACTION_STOP))
    } catch (_: Exception) { }
}

internal fun MainActivity.onScreenCaptureResult(resultCode: Int, data: Intent?) {
    if (resultCode != Activity.RESULT_OK || data == null) {
        sorairoToast(this, "Screen recording cancelled", Toast.LENGTH_SHORT)
        return
    }
    var width: Int
    var height: Int
    if (Build.VERSION.SDK_INT >= 30) {
        val bounds = windowManager.currentWindowMetrics.bounds
        width = bounds.width()
        height = bounds.height()
    } else {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        width = metrics.widthPixels
        height = metrics.heightPixels
    }
    val longSide = maxOf(width, height)
    if (longSide > 1920) {
        val factor = 1920f / longSide
        width = (width * factor).toInt()
        height = (height * factor).toInt()
    }
    width = width / 2 * 2
    height = height / 2 * 2
    val service = Intent(this, ScreenRecordService::class.java)
        .setAction(ScreenRecordService.ACTION_START)
        .putExtra(ScreenRecordService.EXTRA_CODE, resultCode)
        .putExtra(ScreenRecordService.EXTRA_DATA, data)
        .putExtra(ScreenRecordService.EXTRA_W, width)
        .putExtra(ScreenRecordService.EXTRA_H, height)
        .putExtra(ScreenRecordService.EXTRA_DPI, resources.displayMetrics.densityDpi)
    try {
        startForegroundService(service)
    } catch (_: Exception) {
        sorairoToast(this, "Couldn't start the recorder", Toast.LENGTH_LONG)
    }
}

private fun MainActivity.showSudoUnavailable() {
    val p = pal
    val root = trayDialogRoot(p.cBg, p.cAnsi[1])
    root.addView(txt(13f, p.cAnsi[1], "Disable Passwordless Sudo"))
    root.addView(txt(12f, p.cFg, "Android does not use the Linux sudo authentication model, so this desktop-only action has no direct Android equivalent.")
        .apply { setPadding(0, dp(8), 0, dp(12)) })
    root.addView(trayDialogActions("CLOSE" to { activeDialog?.dismiss() }))
    showTrayDialog(root, 480)
}


/**
 * Colours the tray glyphs so they stay readable on the current top bar: every colour is pushed to a
 * minimum contrast against the theme background, and on the see-through bars a soft outline in the
 * background colour keeps them visible over bright wallpaper. Call after the bar mode or theme changes.
 */
internal fun MainActivity.restyleOmarchyActionTray() {
    val bg = pal.cBg or (0xFF shl 24)
    val idle = Contrast.ensure(Contrast.mix(pal.cDim, pal.cFg, 0.55f), bg, 4.5)
    val active = Contrast.ensure(pal.cBlue, bg, 3.5)
    val accent = Contrast.ensure(pal.cAnsi[1], bg, 3.5)
    val halo = when (barMode()) {
        BAR_SOLID -> 0
        BAR_TRANSLUCENT -> (bg and 0x00FFFFFF) or (0x99 shl 24)
        else -> (bg and 0x00FFFFFF) or (0xCC shl 24)
    }
    // The Wi-Fi / audio / display / battery glyphs on the right share the tray's tint and outline.
    if (iconBarInitialized) {
        listOf<OmarchyStatusIconView>(barWifi, barAudio, barDisplay, barBattery)
            .forEach { it.setStyle(idle, halo, bg) }
    }
    val items = actionTrayItems[this] ?: return
    items.values.forEach { item ->
        (item.hit.getChildAt(0) as? OmarchyActionIconView)?.setPalette(idle, active, accent, halo)
    }
}
