package com.kabigonis.sorairo

import android.content.Context
import android.net.ConnectivityManager
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog

/** Built-in speed test: DOWNLOAD and UPLOAD gauges, ping, Start/Stop. Opened from the Wi-Fi panel or `speedtest`. */
internal fun MainActivity.showSpeedTest() {
    val p = pal
    var dialog: AlertDialog? = null
    var test: SpeedTest? = null
    var armedMetered = false

    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(18), dp(20), dp(16))
        background = box(p.cBg or (0xFF shl 24), p.cBlue)
    }
    val st = netState()
    val name = txt(12f, p.cDim, (st.ssid ?: if (st.onWifi) "Wi-Fi" else if (st.connected) "Network" else "Offline").uppercase()).apply {
        gravity = Gravity.CENTER
    }
    root.addView(name, LinearLayout.LayoutParams(-1, -2))

    val wide = resources.displayMetrics.widthPixels >= dp(560)
    val gauges = LinearLayout(this).apply {
        orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
    }
    fun gauge(label: String) = SpeedGaugeView(this, label, p.cDim and 0x00FFFFFF or (0x55 shl 24), p.cBlue, p.cFg, p.cDim, font)
    val downG = gauge("DOWNLOAD")
    val upG = gauge("UPLOAD")
    if (wide) {
        gauges.addView(downG, LinearLayout.LayoutParams(0, -2, 1f))
        gauges.addView(upG, LinearLayout.LayoutParams(0, -2, 1f))
    } else {
        gauges.addView(downG, LinearLayout.LayoutParams(dp(220), -2))
        gauges.addView(upG, LinearLayout.LayoutParams(dp(220), -2).apply { topMargin = dp(8) })
    }
    root.addView(gauges, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

    val status = txt(11f, p.cDim, "Ready").apply { gravity = Gravity.CENTER }
    root.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
    val button: TextView = txt(13f, p.cFg, "START").apply {
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = box(android.graphics.Color.TRANSPARENT, p.cDim)
    }
    root.addView(button, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

    fun keepAwake(on: Boolean) {
        val w = dialog?.window ?: return
        if (on) w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    fun idle(text: String, color: Int = p.cDim) {
        keepAwake(false)
        test = null
        button.text = "START"
        status.text = text
        status.setTextColor(color)
    }

    val listener = object : SpeedTestListener {
        private fun ui(block: () -> Unit) { handler.post { if (dialog?.isShowing == true) block() } }
        override fun onPing(ms: Long) = ui { status.text = "Ping $ms ms" }
        override fun onPhase(phase: SpeedPhase) = ui {
            if (phase == SpeedPhase.DOWNLOAD) downG.setSpeed(0.0) else upG.setSpeed(0.0)
        }
        override fun onLive(phase: SpeedPhase, mbps: Double) = ui {
            if (phase == SpeedPhase.DOWNLOAD) downG.setSpeed(mbps) else upG.setSpeed(mbps)
        }
        override fun onPhaseDone(phase: SpeedPhase, mbps: Double) = ui {
            if (phase == SpeedPhase.DOWNLOAD) downG.setSpeed(mbps) else upG.setSpeed(mbps)
        }
        override fun onFinished() = ui {
            val ping = status.text.toString().removePrefix("Ping ")
            idle("Done  ·  ping $ping")
        }
        override fun onError(message: String) = ui { idle(message, p.cAccent) }
    }

    fun begin() {
        val s = netState()
        if (!s.connected) {
            idle("Offline: connect first", p.cAccent)
            return
        }
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        if (cm.isActiveNetworkMetered && !armedMetered) {
            armedMetered = true
            status.text = "Metered connection: uses up to 150 MB. Tap again to run."
            status.setTextColor(p.cAccent)
            return
        }
        armedMetered = false
        downG.setSpeed(0.0, false)
        upG.setSpeed(0.0, false)
        status.setTextColor(p.cDim)
        status.text = "Pinging..."
        button.text = "STOP"
        keepAwake(true)
        test = SpeedTest(listener).also { it.start() }
    }

    button.setOnClickListener {
        val running = test
        if (running != null) {
            running.cancel()
            idle("Stopped")
        } else {
            begin()
        }
    }

    dialog = AlertDialog.Builder(this).create().apply {
        setView(root)
        setOnDismissListener {
            test?.cancel()
            test = null
        }
        show()
        window?.setBackgroundDrawableResource(android.R.color.transparent)
        window?.setLayout(minOf(resources.displayMetrics.widthPixels - dp(24), dp(if (wide) 640 else 340)), -2)
    }
    root.alpha = 0f
    root.translationY = -dp(8).toFloat()
    root.animate().alpha(1f).translationY(0f).setDuration(170).start()
}
