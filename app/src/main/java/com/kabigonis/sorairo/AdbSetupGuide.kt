package com.kabigonis.sorairo

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.view.Gravity
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AlertDialog

// Step-by-step guide for the optional WRITE_SECURE_SETTINGS grant, done on the tablet itself with Termux and
// Wireless debugging, no computer needed. Every command has a copy button. The ports change each time Wireless
// debugging restarts, so the pair and connect commands show the numbers to fill in as dim <placeholders>; copy
// takes everything before them, and the user types the numbers after pasting in Termux. Opened from the battery
// and network panels, the Permissions screen and `battery adb`.

/** The optional one-time adb command that lets the panels switch Battery Saver, DNS and Night Light themselves. */
internal fun MainActivity.batterySaverGrantCommand(): String =
    "adb shell pm grant $packageName android.permission.WRITE_SECURE_SETTINGS"

internal fun MainActivity.showSecureGrantHelp() {
    val p = pal
    val pkg = packageName
    var dialog: AlertDialog? = null
    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(16), dp(18), dp(12))
    }
    val scroll = ScrollView(this).apply {
        background = box(p.cBg or (0xFF shl 24), p.cBlue)
        isVerticalScrollBarEnabled = false
        addView(root)
    }

    root.addView(txt(15f, p.cBlue, "~/adb-setup"))
    val status = txt(11f, p.cDim, "").apply { setPadding(0, dp(4), 0, dp(6)) }
    root.addView(status)
    fun refreshStatus() {
        val ok = canSetBatterySaver()
        status.text = if (ok) "granted ✓  Power-saver, DNS and Night Light now switch in one tap"
        else "not granted yet. One-time setup, about 2 minutes"
        status.setTextColor(if (ok) p.cGreen else p.cDim)
    }
    refreshStatus()

    fun step(n: Int, text: String) {
        root.addView(txt(12f, p.cFg, "").apply {
            this.text = SpannableStringBuilder().add("$n  ", p.cBlue).add(text, p.cFg)
            setPadding(0, dp(10), 0, dp(2))
        })
    }
    fun note(text: String) {
        root.addView(txt(10f, p.cDim, text).apply { setPadding(dp(16), 0, 0, dp(2)) })
    }
    fun copy(label: String, text: String) {
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText(label, text))
    }
    /**
     * A command box with a copy button. The box is see-through so the theme's normal text colours stay readable.
     * [fill] is shown dim after the command (what to type in) and is not copied. The button itself says "copied"
     * for a moment instead of a toast.
     */
    fun command(cmd: String, fill: String = "") {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = box(Color.TRANSPARENT, p.cDim)
        }
        row.addView(txt(11f, p.cFg, "").apply {
            text = SpannableStringBuilder().add(cmd, p.cFg).add(fill, p.cDim)
            setPadding(dp(10), dp(7), dp(6), dp(7))
            setTextIsSelectable(true)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(txt(11f, p.cBlue, "copy").apply {
            setPadding(dp(10), dp(7), dp(10), dp(7))
            val reset = Runnable {
                text = "copy"
                setTextColor(p.cBlue)
            }
            setOnClickListener {
                copy("adb command", cmd)
                text = "copied"
                setTextColor(p.cGreen)
                removeCallbacks(reset)
                postDelayed(reset, 1200L)
            }
        })
        root.addView(row, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(4), 0, dp(2)) })
    }
    fun link(text: String, onClick: () -> Unit) {
        root.addView(txt(11f, p.cAccent, text).apply {
            setPadding(dp(16), dp(4), 0, dp(4))
            setOnClickListener { onClick() }
        })
    }

    step(1, "Install adb in Termux (only once)")
    command("pkg install android-tools")

    step(2, "Turn on Wireless debugging")
    note("Settings › System › Developer options › Wireless debugging. Connect to Wi-Fi first.")
    note("No Developer options? Settings › About tablet › tap Build number 7 times.")
    link("open developer options ›") {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    step(3, "Pair: tap \"Pair device with pairing code\"")
    note("Keep Settings and Termux side by side in split screen: the code disappears if you leave that screen.")
    command("adb pair localhost:", "<pairing port> <6-digit code>")
    note("Paste, then type the numbers in place of the dim part. Pairing port = the number after the colon under " +
        "IP address & Port in the pairing popup.")

    step(4, "Connect")
    note("Close the pairing popup. The Wireless debugging screen shows its own IP address & Port: it's a different " +
        "port from the pairing one.")
    command("adb connect localhost:", "<connect port>")
    note("Paste, then type that port in place of the dim part.")

    step(5, "Grant")
    command("adb shell pm grant $pkg android.permission.WRITE_SECURE_SETTINGS")
    note("No output means it worked. The status at the top turns green when you come back to Sorairo. You can " +
        "turn Wireless debugging off afterwards.")
    note("If it says \"more than one device\", run adb disconnect, then step 4 again.")

    root.addView(txt(10f, p.cDim, "Undo any time (with adb connected):").apply { setPadding(0, dp(12), 0, dp(2)) })
    command("adb shell pm revoke $pkg android.permission.WRITE_SECURE_SETTINGS")

    root.addView(txt(13f, p.cDim, "CLOSE").apply {
        gravity = Gravity.END
        setPadding(0, dp(12), dp(4), dp(4))
        setOnClickListener { dialog?.dismiss() }
    }, LinearLayout.LayoutParams(-1, -2))

    // Coming back from Termux gives the dialog focus again: re-check whether the grant went through.
    val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { has -> if (has) refreshStatus() }
    scroll.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)

    dialog = AlertDialog.Builder(this).create().apply {
        setView(scroll)
        setOnDismissListener {
            if (scroll.viewTreeObserver.isAlive) scroll.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
        }
        show()
        window?.setBackgroundDrawableResource(android.R.color.transparent)
        window?.setLayout(minOf(resources.displayMetrics.widthPixels - dp(40), dp(460)), -2)
    }
}
