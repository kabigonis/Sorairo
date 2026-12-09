package com.kabigonis.sorairo

import android.content.Context
import android.net.ConnectivityManager
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog

/**
 * Built-in speed test: frameless DOWNLOAD and UPLOAD gauges over the dimmed screen. It starts
 * as soon as it opens. Tap the gauges to stop, tap again to rerun; tap outside to close.
 */
internal fun MainActivity.showSpeedTest() {
    val p = pal
    var dialog: AlertDialog? = null
    var test: SpeedTest? = null
    var armedMetered = false
    var pingText = ""

    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(8), dp(8), dp(8), dp(8))
    }
    val st = netState()
    val name = txt(12f, p.cDim, (st.ssid ?: if (st.onWifi) "Wi-Fi" else if (st.connected) "Network" else "Offline").uppercase()).apply {
        gravity = Gravity.CENTER
        letterSpacing = 0.2f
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
    val gw = dp(if (wide) 240 else 210)
    gauges.addView(downG, LinearLayout.LayoutParams(gw, -2))
    gauges.addView(upG, LinearLayout.LayoutParams(gw, -2).apply {
        if (wide) marginStart = dp(16) else topMargin = dp(4)
    })
    root.addView(gauges, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })

    val status = txt(11f, p.cDim, "").apply { gravity = Gravity.CENTER }
    root.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

    fun keepAwake(on: Boolean) {
        val w = dialog?.window ?: return
        if (on) w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    fun idle(text: String, color: Int = p.cDim) {
        keepAwake(false)
        test = null
        status.text = text
        status.setTextColor(color)
    }

    val listener = object : SpeedTestListener {
        private fun ui(block: () -> Unit) {
            handler.post { if (dialog?.isShowing == true) block() }
        }
        override fun onPing(ms: Long) = ui { pingText = ms.toString(); status.text = "Ping $ms ms" }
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
            idle(if (pingText.isNotEmpty()) "Ping $pingText ms  ·  tap to run again" else "Tap to run again")
        }
        override fun onError(message: String) = ui { idle("$message  ·  tap to retry", p.cAccent) }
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
            status.text = "Metered connection: uses up to 150 MB. Tap to run."
            status.setTextColor(p.cAccent)
            return
        }
        armedMetered = false
        pingText = ""
        downG.setSpeed(0.0, false)
        upG.setSpeed(0.0, false)
        status.setTextColor(p.cDim)
        status.text = "Pinging..."
        keepAwake(true)
        test = SpeedTest(listener).also { it.start() }
    }

    root.setOnClickListener {
        val running = test
        if (running != null) {
            running.cancel()
            idle("Stopped  ·  tap to run again")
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
        window?.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window?.setDimAmount(0.75f)
        window?.setLayout(minOf(resources.displayMetrics.widthPixels - dp(24), dp(if (wide) 560 else 340)), -2)
    }
    root.alpha = 0f
    root.translationY = -dp(8).toFloat()
    root.animate().alpha(1f).translationY(0f).setDuration(170).start()
    begin()
}
