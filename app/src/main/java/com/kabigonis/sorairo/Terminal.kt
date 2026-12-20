package com.kabigonis.sorairo

import android.provider.Settings
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.text.InputType
import android.text.SpannableStringBuilder
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

// Terminal window page, command history and command interpreter.
// Moved verbatim from MainActivity.kt as extension functions on MainActivity.

internal fun MainActivity.buildPage(ws: Int): View {
    val p = pal
    val row = TileLayout(this, dp(12)).apply {
        setPadding(dp(12), dp(8), dp(12), 0)
        setOnLongClickListener { showSettings(); true }
    }
    row.setDockEdge(barDock())
    row.moveModeActive = { moveSource[ws] >= 0 }
    row.onMoveTap = { id -> moveTap(ws, id) }

    // ---- terminal window ----
    val term = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = box(panelColor(), p.cAccent)
    }
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val terminalTitle = txt(12.5f, p.cBlue, "~/terminal").apply {
        setOnLongClickListener {
            if (moveSource[ws] >= 0) moveTap(ws, "terminal")
            else startMove(ws, "terminal")
            true
        }
    }
    col.addView(terminalTitle, LinearLayout.LayoutParams(-1, -2))
    col.addView(buildFetch(ws), LinearLayout.LayoutParams(-1, -2))
    val out = txt(12.5f, termFg()).apply {
        setLineSpacing(0f, 1.15f)
        text = history[ws]
    }
    col.addView(out, LinearLayout.LayoutParams(-1, -2))
    val scroll = ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        isFillViewport = true
        addView(col, FrameLayout.LayoutParams(-1, -2))
    }
    outViews[ws] = out
    outScrolls[ws] = scroll
    term.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

    var input: EditText? = null
    var promptRow: LinearLayout? = null
    if (mode != "drawer") {
        promptRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        promptRow.addView(
            txt(14f, p.cFg, SpannableStringBuilder().add("~ ", p.cBlue).add("❯ ", p.cGreen))
        )
        input = EditText(this).apply {
            setTextColor(termFg())
            setHintTextColor(p.cDim)
            hint = "type an app or command"
            typeface = font
            textSize = 14f
            background = null
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_GO
            setPadding(0, dp(8), 0, dp(8))
            // Tapping the field itself focuses it and opens the keyboard without going through focusInput().
            setOnFocusChangeListener { _, has ->
                if (has) {
                    promptWantsIme = true
                    promptRefocusBudget = 3
                }
            }
            setOnEditorActionListener { v, _, _ ->
                val cmd = v.text.toString().trim()
                v.text = ""
                runCommand(ws, cmd)
                true
            }
        }
        promptRow!!.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        term.addView(promptRow, LinearLayout.LayoutParams(-1, -2))
    }
    val field = input
    terminalPrompts[ws] = field
    fun focusInput() {
        if (field != null) {
            drawerOwnsIme = false
            promptWantsIme = true
            promptRefocusBudget = 3
            field.requestFocus()
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
        }
    }
    fun focusTerminal(showKeyboard: Boolean) {
        if (moveTap(ws, "terminal")) return
        val pinned = pinWindowForFocus[ws]
        if (pinned != null) setWindowFocus(ws, 0, term, pinned)
        else focusedWindow[ws] = 0
        if (showKeyboard) focusInput()
    }

    promptRow?.setOnClickListener {
        focusTerminal(false)
        focusInput()
    }

    term.setOnClickListener { focusTerminal(false) }
    out.setOnClickListener { focusTerminal(false) }
    col.setOnClickListener { focusTerminal(false) }
    scroll.setOnClickListener { focusTerminal(false) }
    // Long-pressing the terminal surface opens configuration.
    // Only the explicit ~/terminal title is the tile-move handle.
    val openTerminalConfig = View.OnLongClickListener { showSettings(); true }
    term.setOnLongClickListener(openTerminalConfig)
    out.setOnLongClickListener(openTerminalConfig)
    col.setOnLongClickListener(openTerminalConfig)
    scroll.setOnLongClickListener(openTerminalConfig)

    terminalWindowForFocus[ws] = term
    val showTerminalWindow = windowShown(ws, "terminal")
    val showPinnedWindow = windowShown(ws, "pinned")
    val showBottomWindow = windowShown(ws, "bottom")
    term.tag = "terminal"
    row.addView(term, ViewGroup.LayoutParams(-1, -1))

    // ---- pinned window ----
    val pinWin = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(12), dp(16), dp(12))
        background = box(panelColor(), p.cDim)
        setOnLongClickListener { showSettings(); true }
    }
    pinWindowForFocus[ws] = pinWin
    pinWin.setOnClickListener {
        if (!moveTap(ws, "pinned")) setWindowFocus(ws, 1, term, pinWin)
    }
    setWindowFocus(ws, focusedWindow[ws], term, pinWin)
    val pinTitle = txt(13f, p.cBlue, "~/pinned")
    pinTitle.setOnLongClickListener { if (moveSource[ws] >= 0) moveTap(ws, "pinned") else startMove(ws, "pinned"); true }
    pinWin.addView(pinTitle)
    val pinList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    pinBoxes[ws] = pinList
    pinWin.addView(pinList, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(10) })
    val defaultPrompt = txt(12.5f, p.cBlue, "Set as default launcher").apply {
        setPadding(0, dp(12), 0, dp(4))
        visibility = View.GONE
        setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }
    }
    defaultLauncherPrompts[ws] = defaultPrompt
    pinWin.addView(defaultPrompt, LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = dp(4)
    })
    fillPins(ws)
    val bottomWin = buildBottomWindow(ws)
    bottomWindowForFocus[ws] = bottomWin
    bottomWin.setOnClickListener { if (!moveTap(ws, "bottom")) setWindowFocus(ws, 2, term, pinWin) }
    pinWin.tag = "pinned"
    bottomWin.tag = "bottom"
    row.addView(pinWin, ViewGroup.LayoutParams(-1, -1))
    row.addView(bottomWin, ViewGroup.LayoutParams(-1, -1))
    tileLayouts[ws] = row
    updateBottomWindowDisplay(ws, false)
    updateMonitorSummary(ws)
    updatePlayerWindow(ws)
    row.configure(layoutModeFor(ws), layoutRatioFor(ws),
        tileOrder(ws),
        buildSet {
            if (showTerminalWindow) add("terminal")
            if (showPinnedWindow) add("pinned")
            if (showBottomWindow) add("bottom")
        }, false)
    return row
}

// ================= terminal =================
internal fun MainActivity.initHistory() {
    for (i in 0..4) history[i].clear()
}

internal fun MainActivity.refreshOut(ws: Int) {
    outViews[ws]?.text = history[ws]
    outScrolls[ws]?.post { outScrolls[ws]?.fullScroll(View.FOCUS_DOWN) }
}

internal fun MainActivity.norm(s: String) = s.lowercase().replace(" ", "")

private const val TERMUX_RUN = "com.termux.permission.RUN_COMMAND"

private fun MainActivity.runMusicScript(name: String): String {
    if (checkSelfPermission(TERMUX_RUN) != PackageManager.PERMISSION_GRANTED) {
        requestPermissions(arrayOf(TERMUX_RUN), 4711)
        return "nd: allow the Termux permission, then run it again"
    }
    return try {
        val intent = Intent("com.termux.RUN_COMMAND")
            .setClassName("com.termux", "com.termux.app.RunCommandService")
            .putExtra("com.termux.RUN_COMMAND_PATH",
                "/data/data/com.termux/files/home/.shortcuts/$name")
            .putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        startService(intent)
        "nd: sent $name to Termux"
    } catch (e: Exception) {
        "nd: couldn't reach Termux (${e.message})"
    }
}

private const val STATUS_ACTION = "com.kabigonis.sorairo.MUSIC_STATUS"

private var liveGen = 0
private var liveStart = -1
private var liveEnd = -1
private var liveActiveGen = -1
private var liveWs = 0
private var livePaused = false
private var liveObserved = false
private const val LIVE_EVERY_MS = 10_000L
private const val LIVE_MAX_MS = 5 * 60_000L

private fun MainActivity.statusSoon(ws: Int) {
    if (checkSelfPermission(TERMUX_RUN) == PackageManager.PERMISSION_GRANTED) {
        outViews[ws]?.postDelayed({ musicStatus(ws) }, 4000)
    }
}

// Live status pauses when the launcher leaves the screen and resumes when it returns.
private fun MainActivity.observeLiveLifecycle() {
    if (liveObserved) return
    liveObserved = true
    lifecycle.addObserver(androidx.lifecycle.LifecycleEventObserver { _, event ->
        if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
            if (liveActiveGen == liveGen) { livePaused = true; liveGen++ }
        } else if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
            if (livePaused) { livePaused = false; musicWatch(liveWs, 0L, true) }
        }
    })
}

private fun MainActivity.musicWatch(ws: Int, firstDelay: Long, keepBlock: Boolean = false) {
    if (checkSelfPermission(TERMUX_RUN) != PackageManager.PERMISSION_GRANTED) return
    liveGen++
    if (!keepBlock) { liveStart = -1; liveEnd = -1 }
    val gen = liveGen
    liveActiveGen = gen
    liveWs = ws
    observeLiveLifecycle()
    val t0 = SystemClock.elapsedRealtime()
    outViews[ws]?.postDelayed({ musicTick(ws, gen, t0) }, firstDelay)
}

private fun MainActivity.musicTick(ws: Int, gen: Int, t0: Long) {
    if (gen != liveGen) return
    if (SystemClock.elapsedRealtime() - t0 > LIVE_MAX_MS) {
        liveGen++
        history[ws].add("nd: live status stopped after 5 min (nd watch to resume)\n", pal.cDim)
        refreshOut(ws)
        return
    }
    musicStatus(ws, true)
    outViews[ws]?.postDelayed({ musicTick(ws, gen, t0) }, LIVE_EVERY_MS)
}

private fun MainActivity.musicStatus(ws: Int, live: Boolean = false) {
    val p = pal
    if (checkSelfPermission(TERMUX_RUN) != PackageManager.PERMISSION_GRANTED) {
        requestPermissions(arrayOf(TERMUX_RUN), 4711)
        history[ws].add("nd: allow the Termux permission, then run it again\n", p.cDim)
        return
    }
    val gen = liveGen
    val receiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            try { unregisterReceiver(this) } catch (_: Exception) {}
            if (live && gen != liveGen) return
            val r = i.getBundleExtra("result")
            val out = r?.getString("stdout").orEmpty().trim()
            val failed = out.isEmpty()
            val lines = if (failed) listOf("nd: no status back (is musicstatus installed in Termux?)") else out.lines()
            val sb = history[ws]
            if (live && liveStart >= 0 && liveEnd == sb.length) sb.delete(liveStart, liveEnd)
            val from = sb.length
            lines.forEachIndexed { n, l ->
                val color = when {
                    failed -> p.cDim
                    n == 0 && l.contains("live") -> p.cGreen
                    n == 0 -> p.cDim
                    else -> termFg()
                }
                sb.add(l + "\n", color)
            }
            if (live) { liveStart = from; liveEnd = sb.length }
            refreshOut(ws)
        }
    }
    val filter = android.content.IntentFilter(STATUS_ACTION)
    if (android.os.Build.VERSION.SDK_INT >= 33) {
        registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
    } else {
        @Suppress("UnspecifiedRegisterReceiverFlag")
        registerReceiver(receiver, filter)
    }
    val flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT or
        (if (android.os.Build.VERSION.SDK_INT >= 31) android.app.PendingIntent.FLAG_MUTABLE else 0)
    val pending = android.app.PendingIntent.getBroadcast(
        this, 0, Intent(STATUS_ACTION).setPackage(packageName), flags)
    try {
        val intent = Intent("com.termux.RUN_COMMAND")
            .setClassName("com.termux", "com.termux.app.RunCommandService")
            .putExtra("com.termux.RUN_COMMAND_PATH",
                "/data/data/com.termux/files/usr/bin/musicstatus")
            .putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            .putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", pending)
        startService(intent)
        if (!live) history[ws].add("nd: asking Termux...\n", p.cDim)
    } catch (e: Exception) {
        try { unregisterReceiver(receiver) } catch (_: Exception) {}
        history[ws].add("nd: couldn't reach Termux (${e.message})\n", p.cDim)
    }
}

internal fun MainActivity.runCommand(ws: Int, line: String) {
    val p = pal
    val sb = history[ws]
    val fg = termFg()
    sb.add("~ ", p.cBlue).add("❯ ", p.cGreen).add("$line\n", fg)
    fun say(s: String, c: Int = fg) {
        sb.add(s + "\n", c)
    }

    if (line.isNotEmpty()) {
        val parts = line.split(Regex("\\s+"), 2)
        val cmd = parts[0].lowercase()
        if (cmd != "nd" && cmd != "ndstatus") liveGen++
        val arg = parts.getOrElse(1) { "" }.trim()
        when (cmd) {
            "help" -> listOf(
                "  help           this list",
                "  clear          clear screen",
                "  barreset       put the bar modules back and dock it on top (long-press a module to move it)",
                "  bar <edge>     dock the bar: top|bottom|left|right (or long-press an empty part of it and drag)",
                "  fetch          refresh system info",
                "  panel <mode>   set bottom window: monitor/player",
                "  layout <name>  set layout: dwindle/columns/rows",
                "  ratio <30-70>  set primary split percentage",
                "  swap <a> <b>  swap terminal/pinned/bottom",
                "  swap          swap focused window with next",
                "  focus next|prev|left|right|up|down  move focus highlight",
                "  logo [name]    arch/omarchy/image/none",
                "  ws <1-5>       switch workspace",
                "  theme [name]   change theme",
                "  font [name]    change font",
                "  wall           open wallpaper library",
                "  wall clear     clear current wallpaper",
                "  config         open settings",
                "  pin <app>      pin to this workspace",
                "  unpin <app>    unpin it",
                "  hide <app>     hide app from launcher",
                "  unhide <app>   show it again",
                "  hidden         list hidden apps",
                "  ls             list apps",
                "  battery        battery panel (also: tap the % in the bar)",
                "  battery adb    optional adb grant for Power-saver and DNS switching",
                "  display        brightness, text size and UI scale",
                "  audio          volume and mute",
                "  network        Wi-Fi stats and DNS provider (also: net)",
                "  dns custom <h> set the custom DNS hostname",
                "  scale <x>      UI scale, e.g. scale 1.25 (scale 1 resets)",
                "  vpn            open your vpn / DNS app (e.g. DNSNet)",
                "  sudo [cmd]     authenticate privileged actions with your screen lock",
                "  sudo -k        lock sudo now (sudo passwordless on|off)",
                "  night [on|off] Night Light (needs secure-settings grant for direct switching)",
                "  awake [on|off] stay awake (sudo for system-wide change)",
                "  dnd [on|off]   silence/allow notifications",
                "  rec [stop]     screen recording to Movies/Sorairo",
                "  remind <min>   set a countdown (remind off clears it)",
                "  nd             start the music server (and Tailscale)",
                "  ndo            stop the music server (also: nd off)",
                "  nd status      server state, uptime, last stop (also: ndstatus)",
                "  nd watch       live status, refreshes every 10s (nd watch off stops)",
                "  <app name>     launch (fuzzy match)"
            ).forEach { say(it) }
            "clear" -> sb.clear()
            "nd" -> when (arg.lowercase()) {
                "status" -> musicStatus(ws)
                "watch" -> {
                    say("nd: live status (every 10s; pauses when you leave the launcher; stops after 5 min or on any other command)", p.cDim)
                    musicWatch(ws, 0L)
                }
                "watch off", "unwatch" -> { liveGen++; say("nd: live status stopped", p.cDim) }
                "off" -> { liveGen++; say(runMusicScript("MusicOff"), p.cGreen); statusSoon(ws) }
                else -> { say(runMusicScript("Music"), p.cGreen); musicWatch(ws, 3000L) }
            }
            "ndo" -> { say(runMusicScript("MusicOff"), p.cGreen); statusSoon(ws) }
            "ndstatus" -> musicStatus(ws)
            "barreset" -> {
                if (barLocked()) say("bar is locked: unlock it from the tray first", p.cDim)
                else { resetBarLayout(); setBarDock(DOCK_TOP); say("bar layout reset", p.cGreen) }
            }
            "bar" -> {
                val edge = dockFromName(arg)
                when {
                    arg.isEmpty() -> say("bar dock: ${dockName(barDock())}  (bar top|bottom|left|right)", p.cGreen)
                    edge != null && barLocked() -> say("bar is locked: unlock it from the tray first", p.cDim)
                    edge != null -> { setBarDock(edge); say("bar docked ${dockName(edge)}", p.cGreen) }
                    else -> say("usage: bar top|bottom|left|right", p.cDim)
                }
            }
            "fetch", "fastfetch", "neofetch" -> refreshFetch(ws)
            "layout" -> {
                if (arg.isEmpty()) say("layout: ${layoutModeFor(ws)}", p.cGreen)
                else if (arg in setOf("dwindle", "columns", "rows")) {
                    setLayoutMode(ws, arg)
                    say("layout set to $arg", p.cGreen)
                } else say("usage: layout dwindle|columns|rows", p.cDim)
            }
            "swap" -> {
                val names = arg.split(Regex("\\s+")).filter { it.isNotBlank() }
                val ok = if (names.size >= 2) swapTileNames(ws, names[0], names[1]) else {
                    val visible = tileOrder(ws).filter { windowShown(ws, it) }
                    val current = tileIds.getOrElse(focusedWindow[ws]) { "terminal" }
                    val i = visible.indexOf(current)
                    i >= 0 && visible.size > 1 && swapTileNames(ws, current, visible[(i + 1) % visible.size])
                }
                say(if (ok) "windows swapped" else "usage: swap [terminal|pinned|bottom] [terminal|pinned|bottom]", if (ok) p.cGreen else p.cDim)
            }
            "focus" -> when (arg.lowercase()) {
                "next" -> stepFocus(ws, 1)
                "prev", "previous" -> stepFocus(ws, -1)
                "left", "right", "up", "down" -> {
                    val dir = arg.lowercase()
                    val moved = focusDirection(
                        ws,
                        if (dir == "left") -1 else if (dir == "right") 1 else 0,
                        if (dir == "up") -1 else if (dir == "down") 1 else 0
                    )
                    if (!moved) say("no window to the $dir", p.cDim)
                }
                else -> say("usage: focus next|prev|left|right|up|down", p.cDim)
            }
            "ratio" -> {
                val value = arg.toIntOrNull()
                if (value != null && value in 30..70) {
                    setLayoutRatio(ws, value)
                    say("layout ratio set to $value%", p.cGreen)
                } else say("usage: ratio 30-70", p.cDim)
            }
            "panel" -> {
                if (arg == "monitor" || arg == "player") {
                    setBottomWindowForWorkspace(ws, arg)
                    updateBottomWindowDisplay(ws, true)
                    if (ws == curWs) updateBottomWindowRuntime()
                } else {
                    say("usage: panel monitor|player", p.cDim)
                }
            }
            "ws" -> {
                val n = arg.toIntOrNull()
                if (n != null && n in 1..5) pager.setCurrentItem(n - 1, true)
                else say("usage: ws 1-5", p.cDim)
            }
            "wall", "wallpaper" -> {
                if (arg.equals("clear", true)) {
                    clearCurrentWallpaper()
                    say("wallpaper cleared", p.cGreen)
                } else {
                    openWallpaperPage()
                }
            }
            "config", "settings" -> showSettings()
            "logo" -> {
                val i = logoNames.indexOfFirst { it.startsWith(arg.lowercase()) }
                if (arg.isEmpty() || i < 0) {
                    say("logos: " + logoNames.joinToString(", "), p.cDim)
                } else if (logoNames[i] == "image") {
                    pickLogo.launch(arrayOf("image/*"))
                } else {
                    prefs.edit().putInt("logo", i).apply()
                    refreshFetchLogos()
                    return
                }
            }
            "theme" -> {
                val i = pals.indexOfFirst { norm(it.name).contains(norm(arg)) }
                if (arg.isEmpty() || i < 0) {
                    say("themes: " + pals.joinToString(", ") { it.name.lowercase() }, p.cDim)
                } else {
                    prefs.edit().putInt("theme", i).apply()
                    rebuild(false)
                    onThemeApplied(i)
                    return
                }
            }
            "font" -> {
                val i = fontNames.indexOfFirst { it.contains(arg.lowercase()) }
                if (arg.isEmpty() || i < 0) {
                    say("fonts: " + fontNames.joinToString(", "), p.cDim)
                } else {
                    prefs.edit().putInt("font", i).apply()
                    rebuild(false)
                    return
                }
            }
            "pin", "unpin" -> {
                val a = matches(arg).firstOrNull()
                if (arg.isEmpty() || a == null) {
                    say("usage: $cmd <app>", p.cDim)
                } else {
                    val has = a.pkg in pins(ws)
                    if ((cmd == "pin" && !has) || (cmd == "unpin" && has)) togglePin(ws, a)
                    say(if (cmd == "pin") "pinned ${a.label}" else "unpinned ${a.label}", p.cGreen)
                }
            }
            "hide" -> {
                val a = matches(arg).firstOrNull()
                if (arg.isEmpty() || a == null) {
                    say("usage: hide <app>", p.cDim)
                } else {
                    toggleHidden(a)
                    say("hidden ${a.label}", p.cGreen)
                }
            }
            "unhide" -> {
                val h = hiddenSet()
                val a = allApps.firstOrNull {
                    it.pkg in h && it.label.lowercase().contains(arg.lowercase())
                }
                if (arg.isEmpty() || a == null) {
                    say("usage: unhide <app>  (see: hidden)", p.cDim)
                } else {
                    toggleHidden(a)
                    say("unhidden ${a.label}", p.cGreen)
                }
            }
            "hidden" -> {
                val h = hiddenSet()
                val names = allApps.filter { it.pkg in h }.joinToString("  ") { it.label.lowercase() }
                say(if (names.isEmpty()) "no hidden apps" else names, p.cDim)
            }
            "display" -> showDisplayPanel()
            "audio" -> showAudioPanel()
            "network", "net" -> showNetworkPanel()
            "dns" -> {
                val a = arg.split(" ", limit = 2)
                if (a[0] == "custom" && a.size > 1 && a[1].isNotBlank()) {
                    prefs.edit().putString("dns_custom", a[1].trim()).apply()
                    say("custom DNS host: ${a[1].trim()}", p.cGreen)
                } else {
                    val names = listOf("DHCP", "Cloudflare", "Google", "Custom")
                    say("dns provider: ${names[currentDnsProvider()]}  (set a custom host: dns custom <host>)", p.cDim)
                }
            }
            "scale" -> {
                val v = arg.removeSuffix("x").toFloatOrNull()
                if (v == null || v < 0.75f || v > 2.5f) {
                    say("usage: scale <0.75-2.5>   (current ${formatScale(uiScale)})", p.cDim)
                } else {
                    setUiScale(v)
                    say("scale ${formatScale(v)}", p.cGreen)
                    rebuild(false)
                }
            }
            "battery", "batt" -> if (arg == "adb") {
                say("optional, for power users: switch Battery Saver from the panel", p.cDim)
                say("1. enable Wireless debugging, pair it with adb", p.cDim)
                say("2. run: ${batterySaverGrantCommand()}", p.cFg)
                say("without it the panel opens Android's Battery Saver settings", p.cDim)
                showSecureGrantHelp()
            } else showBatteryPanel()
            "vpn" -> launchVpn()
            "sudo" -> handleSudoCommand(ws, arg)
            "night", "awake", "dnd", "rec", "remind" -> handleTrayCommand(ws, cmd, arg)
            "ls" -> say(apps.joinToString("  ") { it.label.lowercase() }, p.cDim)
            else -> {
                val a = matches(line).firstOrNull()
                if (a != null) {
                    say("launching ${a.label}...", p.cGreen)
                    refreshOut(ws)
                    launchApp(a)
                    return
                } else {
                    say("command not found: $line", p.cAccent)
                }
            }
        }
    }
    if (sb.length > 8000) sb.delete(0, sb.length - 5000)
    refreshOut(ws)
}
