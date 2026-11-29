package com.kabigonis.sorairo

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.provider.Settings
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog

// Step-by-step guide for the optional WRITE_SECURE_SETTINGS grant, done on the tablet itself with Termux and
// Wireless debugging, no computer needed. The user only types the two port numbers and the pairing code; every
// command is built from them and has its own copy button. Opened from the battery and network panels, the
// Permissions screen and the `battery adb` terminal command.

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
        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
    }
    val updaters = mutableListOf<() -> Unit>()
    /** A command box with a copy button. [build] returns null while a number it needs is still missing. */
    fun command(display: () -> String, build: () -> String?, missing: String = "Fill in the numbers above first") {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = box(p.cSel, p.cDim)
        }
        val cmdV = txt(11f, p.cFg, "").apply {
            typeface = Typeface.MONOSPACE
            setPadding(dp(10), dp(7), dp(6), dp(7))
            setTextIsSelectable(true)
        }
        val copyV = txt(11f, p.cAccent, "copy").apply {
            setPadding(dp(10), dp(7), dp(10), dp(7))
            setOnClickListener {
                val c = build()
                if (c == null) Toast.makeText(this@showSecureGrantHelp, missing, Toast.LENGTH_SHORT).show()
                else copy("adb command", c)
            }
        }
        row.addView(cmdV, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(copyV)
        root.addView(row, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(4), 0, dp(2)) })
        val update = {
            cmdV.text = display()
            copyV.alpha = if (build() == null) 0.45f else 1f
        }
        updaters.add(update)
        update()
    }
    fun numField(hintText: String, maxLen: Int): EditText = EditText(this).apply {
        hint = hintText
        textSize = 13f * uiScale * (uiTextSize / 13f)
        setTextColor(p.cFg)
        setHintTextColor(p.cDim)
        typeface = font
        setSingleLine()
        inputType = InputType.TYPE_CLASS_NUMBER
        imeOptions = EditorInfo.IME_ACTION_DONE
        filters = arrayOf(InputFilter.LengthFilter(maxLen))
        background = box(Color.TRANSPARENT, p.cDim)
        setPadding(dp(10), dp(7), dp(10), dp(7))
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { updaters.forEach { it() } }
        })
    }
    fun fieldRow(vararg fields: EditText) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fields.forEachIndexed { i, f ->
            row.addView(f, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i < fields.size - 1) marginEnd = dp(8) })
        }
        root.addView(row, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(4), 0, dp(2)) })
    }
    fun link(text: String, onClick: () -> Unit) {
        root.addView(txt(11f, p.cAccent, text).apply {
            setPadding(dp(16), dp(4), 0, dp(4))
            setOnClickListener { onClick() }
        })
    }
    fun EditText.num(): String? = text.toString().trim().takeIf { it.isNotEmpty() }

    step(1, "Install adb in Termux (only once)")
    command({ "pkg install android-tools" }, { "pkg install android-tools" })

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
    note("Port = the number after the colon under IP address & Port. Code = the 6-digit Wi-Fi pairing code.")
    val pairPort = numField("pairing port", 5)
    val pairCode = numField("6-digit code", 6)
    fieldRow(pairPort, pairCode)
    command(
        { "adb pair localhost:${pairPort.num() ?: "<port>"} ${pairCode.num() ?: "<code>"}" },
        { val a = pairPort.num(); val b = pairCode.num(); if (a != null && b != null) "adb pair localhost:$a $b" else null },
        "Fill in the pairing port and code first"
    )

    step(4, "Connect")
    note("Close the pairing popup. Use the port under IP address & Port on the Wireless debugging screen: it's a different number from the pairing port.")
    val connPort = numField("connect port", 5)
    fieldRow(connPort)
    command(
        { "adb connect localhost:${connPort.num() ?: "<port>"}" },
        { connPort.num()?.let { "adb connect localhost:$it" } },
        "Fill in the connect port first"
    )

    step(5, "Grant")
    command(
        { "adb -s localhost:${connPort.num() ?: "<port>"} shell pm grant $pkg android.permission.WRITE_SECURE_SETTINGS" },
        { connPort.num()?.let { "adb -s localhost:$it shell pm grant $pkg android.permission.WRITE_SECURE_SETTINGS" } },
        "Fill in the connect port first"
    )
    note("No output means it worked. The status at the top turns green when you come back to Sorairo. You can turn Wireless debugging off afterwards.")

    root.addView(txt(10f, p.cDim, "Undo any time (with adb connected):").apply { setPadding(0, dp(12), 0, dp(2)) })
    command(
        { "adb shell pm revoke $pkg android.permission.WRITE_SECURE_SETTINGS" },
        { "adb shell pm revoke $pkg android.permission.WRITE_SECURE_SETTINGS" }
    )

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
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }
}
