package com.motostyle.launcher

import android.Manifest
import android.app.AlertDialog
import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.net.Uri
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class LauncherApp(val label: String, val packageName: String)
private data class AppFolder(val name: String, val packages: MutableList<String>)

class MainActivity : android.app.Activity() {
    private val prefs by lazy { getSharedPreferences("launcher_preferences", MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private lateinit var homeContent: LinearLayout
    private lateinit var clock: TextView
    private lateinit var batteryPill: TextView
    private var overlay: View? = null
    private var batteryReceiverRegistered = false
    private var torchOn = false
    private var torchCameraId: String? = null
    private val apps = mutableListOf<LauncherApp>()
    private var touchDownY = 0f
    private var touchDownX = 0f
    private var pendingTorchEnable = false

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            updateBatteryPill(intent)
        }
    }

    private val clockTicker = object : Runnable {
        override fun run() {
            if (::clock.isInitialized) updateClock()
            handler.postDelayed(this, 30_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.rgb(17, 23, 19)
        loadApps()
        buildHome()
        updateClock()
        handler.post(clockTicker)
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        registerReceiver(batteryReceiver, filter)
        batteryReceiverRegistered = true
        updateBatteryPill(registerReceiver(null, filter))
    }

    override fun onDestroy() {
        handler.removeCallbacks(clockTicker)
        if (batteryReceiverRegistered) unregisterReceiver(batteryReceiver)
        super.onDestroy()
    }

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                touchDownX = event.x
                touchDownY = event.y
            }
            android.view.MotionEvent.ACTION_UP -> {
                val dy = event.y - touchDownY
                val dx = event.x - touchDownX
                if (overlay == null && kotlin.math.abs(dy) > 100 && kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.2f) {
                    if (dy < 0) showAppDrawer() else showControlPanel()
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onBackPressed() {
        if (overlay != null) closeOverlay() else super.onBackPressed()
    }

    private fun loadApps() {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolves = if (Build.VERSION.SDK_INT >= 33) {
            packageManager.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(intent, 0)
        }
        apps.clear()
        apps.addAll(resolves.map {
            LauncherApp(it.loadLabel(packageManager).toString(), it.activityInfo.packageName)
        }.distinctBy { it.packageName }.sortedBy { it.label.lowercase(Locale.getDefault()) })
    }

    private fun buildHome() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.argb(155, 17, 23, 19)) }
        homeContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(10))
        }

        batteryPill = textView("●  Checking battery", 12f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(10), dp(18), dp(10))
            background = rounded(Color.BLACK, 40)
            setOnClickListener { showBatteryDetails(null) }
        }
        homeContent.addView(batteryPill, centeredWrap())

        clock = textView("", 70f, Color.rgb(237, 244, 238)).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(36), 0, 0)
            setOnClickListener {
                prefs.edit().putInt("clock_style", (prefs.getInt("clock_style", 0) + 1) % 3).apply()
                updateClock()
            }
            setOnLongClickListener { showHomeSettings(); true }
        }
        homeContent.addView(clock, centeredWrap())

        val date = textView("", 16f, Color.rgb(184, 196, 187)).apply {
            gravity = Gravity.CENTER
            text = SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()).format(Date())
            setPadding(0, 0, 0, dp(22))
            setOnLongClickListener { showHomeSettings(); true }
        }
        homeContent.addView(date, centeredWrap())

        val musicRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = rounded(Color.rgb(34, 43, 37), 26)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        listOf("⏮", "▶ / ❚❚", "⏭").forEachIndexed { index, label ->
            val button = textView(label, if (index == 1) 18f else 20f, Color.WHITE).apply {
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(7), dp(14), dp(7))
                setOnClickListener { sendMediaKey(if (index == 0) KeyEvent.KEYCODE_MEDIA_PREVIOUS else if (index == 1) KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE else KeyEvent.KEYCODE_MEDIA_NEXT) }
            }
            musicRow.addView(button)
        }
        homeContent.addView(musicRow, centeredWrap())

        val scroll = android.widget.ScrollView(this).apply { isFillViewport = false }
        val workspace = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(18), 0, dp(12))
        }
        scroll.addView(workspace)
        homeContent.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val folders = readFolders()
        if (folders.isNotEmpty()) {
            val folderRow = LinearLayout(this).apply {
                gravity = Gravity.CENTER
                orientation = LinearLayout.HORIZONTAL
            }
            folders.forEach { folder ->
                val folderView = textView("▦\n${folder.name}", 13f, Color.WHITE).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    setOnClickListener { showFolder(folder) }
                    setOnLongClickListener { showFolderActions(folder); true }
                }
                folderRow.addView(folderView, LinearLayout.LayoutParams(0, dp(70), 1f))
            }
            workspace.addView(folderRow)
        }

        val dockPackages = readDock()
        val dockApps = dockPackages.mapNotNull { pkg -> apps.find { it.packageName == pkg } }.take(4)
        val dock = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            orientation = LinearLayout.HORIZONTAL
            background = rounded(Color.rgb(34, 43, 37), 30)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        dockApps.forEach { app -> dock.addView(appView(app, true), LinearLayout.LayoutParams(0, dp(74), 1f)) }
        repeat(4 - dockApps.size) {
            val placeholder = textView("+", 24f, Color.rgb(145, 158, 148)).apply {
                gravity = Gravity.CENTER
                setOnClickListener { chooseDockApp() }
                setOnLongClickListener { showHomeSettings(); true }
            }
            dock.addView(placeholder, LinearLayout.LayoutParams(0, dp(74), 1f))
        }
        homeContent.addView(dock)

        val hint = textView("Swipe up for apps  •  Swipe down for controls", 12f, Color.rgb(132, 148, 137)).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(9), 0, dp(4))
        }
        homeContent.addView(hint)
        root.addView(homeContent, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        renderWorkspace(workspace)
        root.setOnLongClickListener { showHomeSettings(); true }
        root.isLongClickable = true
    }

    private fun renderWorkspace(workspace: LinearLayout) {
        val grid = GridLayout(this).apply {
            columnCount = prefs.getInt("columns", 4)
            useDefaultMargins = false
        }
        val excluded = readDock().toSet() + readFolders().flatMap { it.packages }
        apps.filter { it.packageName !in excluded }.forEach { app ->
            val cell = appView(app, false)
            val width = resources.displayMetrics.widthPixels / grid.columnCount - dp(16)
            grid.addView(cell, GridLayout.LayoutParams().apply {
                this.width = width
                height = dp(88)
                setMargins(dp(4), dp(3), dp(4), dp(3))
            })
        }
        workspace.addView(grid)
    }

    private fun appView(app: LauncherApp, inDock: Boolean): View {
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(3), dp(4), dp(3), dp(4))
            setOnClickListener { launchApp(app) }
            setOnLongClickListener { showAppActions(app); true }
        }
        val icon = ImageView(this).apply {
            try {
                setImageDrawable(packageManager.getApplicationIcon(app.packageName))
            } catch (_: PackageManager.NameNotFoundException) {
                setImageResource(android.R.drawable.sym_def_app_icon)
            }
            val size = if (inDock) 36 else 42
            layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
            if (prefs.getBoolean("themed_icons", false)) setColorFilter(Color.rgb(184, 244, 209), android.graphics.PorterDuff.Mode.SRC_ATOP)
        }
        cell.addView(icon)
        if (!prefs.getBoolean("hide_names", false)) {
            cell.addView(textView(app.label, 11f, Color.rgb(232, 239, 233)).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(4), 0, 0)
            })
        }
        return cell
    }

    private fun showAppDrawer() {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(34), dp(20), dp(20))
            background = rounded(Color.rgb(29, 37, 32), 30)
        }
        panel.addView(textView("All apps", 24f, Color.WHITE).apply {
            setPadding(dp(4), 0, 0, dp(12))
        })
        val search = EditText(this).apply {
            hint = "Search apps"
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(155, 169, 158))
            background = rounded(Color.rgb(47, 57, 50), 22)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        panel.addView(search)
        val list = android.widget.ScrollView(this)
        val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        list.addView(results)
        panel.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        fun populate(filter: String) {
            results.removeAllViews()
            apps.filter { it.label.contains(filter, true) }.forEach { app ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(9), dp(8), dp(9))
                    setOnClickListener { closeOverlay(); launchApp(app) }
                    setOnLongClickListener { closeOverlay(); showAppActions(app); true }
                }
                val icon = ImageView(this).apply {
                    setImageDrawable(packageManager.getApplicationIcon(app.packageName))
                    layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
                    if (prefs.getBoolean("themed_icons", false)) setColorFilter(Color.rgb(184, 244, 209), android.graphics.PorterDuff.Mode.SRC_ATOP)
                }
                row.addView(icon)
                row.addView(textView(app.label, 16f, Color.WHITE).apply {
                    setPadding(dp(14), 0, 0, 0)
                })
                results.addView(row)
            }
        }
        populate("")
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = populate(s?.toString().orEmpty())
            override fun afterTextChanged(s: Editable?) = Unit
        })
        showOverlay(panel, fromBottom = true)
        search.requestFocus()
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
    }

    private fun showControlPanel() {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(34), dp(20), dp(24))
            background = rounded(Color.rgb(29, 37, 32), 30)
        }
        panel.addView(textView("Quick controls", 24f, Color.WHITE).apply { setPadding(0, 0, 0, dp(18)) })
        val grid = GridLayout(this).apply { columnCount = 2 }
        val tiles = listOf(
            "Flashlight" to { toggleTorch() },
            "Wi-Fi" to { openSystem(Settings.Panel.ACTION_INTERNET_CONNECTIVITY, Settings.ACTION_WIFI_SETTINGS) },
            "Bluetooth" to { openSystem(Settings.ACTION_BLUETOOTH_SETTINGS) },
            "Volume" to { showVolumeControl() },
            "Battery" to { showBatteryDetails(null) },
            "Settings" to { openSystem(Settings.ACTION_SETTINGS) }
        )
        tiles.forEach { (label, action) ->
            val tile = textView(label, 16f, Color.WHITE).apply {
                gravity = Gravity.CENTER
                background = rounded(Color.rgb(51, 65, 55), 22)
                setOnClickListener { action() }
                setOnLongClickListener { chooseTileSize(label); true }
            }
            val large = prefs.getBoolean("tile_large_$label", true)
            grid.addView(tile, GridLayout.LayoutParams().apply {
                width = 0
                height = dp(if (large) 92 else 62)
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(dp(4), dp(4), dp(4), dp(4))
            })
        }
        panel.addView(grid)
        panel.addView(textView("Long-press a tile to resize it", 12f, Color.rgb(164, 178, 167)).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        })
        showOverlay(panel, fromBottom = false)
    }

    private fun showOverlay(panel: View, fromBottom: Boolean) {
        if (Build.VERSION.SDK_INT >= 31) {
            homeContent.setRenderEffect(RenderEffect.createBlurEffect(18f, 18f, Shader.TileMode.CLAMP))
        }
        val backdrop = FrameLayout(this).apply {
            setBackgroundColor(0xAA000000.toInt())
            setOnClickListener { closeOverlay() }
        }
        val panelParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            if (fromBottom) (resources.displayMetrics.heightPixels * .88f).toInt() else ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        ).apply {
            leftMargin = dp(12)
            rightMargin = dp(12)
            bottomMargin = dp(10)
        }
        (panel.parent as? ViewGroup)?.removeView(panel)
        backdrop.addView(panel, panelParams)
        root.addView(backdrop, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        overlay = backdrop
        backdrop.alpha = 0f
        panel.translationY = dp(36).toFloat()
        backdrop.animate().alpha(1f).setDuration(180).start()
        panel.animate().translationY(0f).setDuration(220).start()
    }

    private fun closeOverlay() {
        val current = overlay ?: return
        overlay = null
        current.animate().alpha(0f).setDuration(150).withEndAction {
            root.removeView(current)
            if (Build.VERSION.SDK_INT >= 31) homeContent.setRenderEffect(null)
        }.start()
    }

    private fun showBatteryDetails(intent: Intent?) {
        val data = intent ?: registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val health = when (data?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheated"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over voltage"
            BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
            else -> "Unknown"
        }
        val temp = data?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)?.takeIf { it >= 0 }
            ?.let { String.format(Locale.getDefault(), "%.1f °C", it / 10f) } ?: "Not reported"
        val cycles = data?.extras?.getInt(BatteryManager.EXTRA_CYCLE_COUNT, -1)?.takeIf { it >= 0 }
            ?.toString() ?: "Not reported by this device"
        AlertDialog.Builder(this)
            .setTitle("Battery details")
            .setMessage("Health: $health\nTemperature: $temp\nCharge cycles: $cycles")
            .setPositiveButton("OK", null)
            .show()
    }

    private fun updateBatteryPill(intent: Intent?) {
        if (!::batteryPill.isInitialized || intent == null) return
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val percent = (level * 100 / scale).coerceAtLeast(0)
        val status = when (intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
            BatteryManager.BATTERY_STATUS_FULL -> "Full"
            else -> "Battery"
        }
        batteryPill.text = "●  $status  ·  $percent%"
        batteryPill.setOnClickListener { showBatteryDetails(intent) }
    }

    private fun updateClock() {
        val now = Date()
        val style = prefs.getInt("clock_style", 0)
        val pattern = when (style) {
            1 -> "HH mm"
            2 -> "h:mm a"
            else -> if (android.text.format.DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm"
        }
        clock.text = SimpleDateFormat(pattern, Locale.getDefault()).format(now)
        clock.textSize = if (style == 2) 58f else 70f
    }

    private fun sendMediaKey(keyCode: Int) {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        val now = android.os.SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
    }

    private fun toggleTorch() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            pendingTorchEnable = true
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 71)
            return
        }
        try {
            val manager = getSystemService(CAMERA_SERVICE) as CameraManager
            if (torchCameraId == null) torchCameraId = manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            val id = torchCameraId ?: run {
                Toast.makeText(this, "No flashlight is available", Toast.LENGTH_SHORT).show()
                return
            }
            torchOn = !torchOn
            manager.setTorchMode(id, torchOn)
            Toast.makeText(this, if (torchOn) "Flashlight on" else "Flashlight off", Toast.LENGTH_SHORT).show()
        } catch (exception: Exception) {
            torchOn = false
            Toast.makeText(this, "Could not change flashlight: ${exception.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 71 && pendingTorchEnable && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            pendingTorchEnable = false
            toggleTorch()
        }
    }

    private fun openSystem(primaryAction: String, fallbackAction: String? = null) {
        try {
            startActivity(Intent(primaryAction))
        } catch (_: Exception) {
            if (fallbackAction != null) {
                try {
                    startActivity(Intent(fallbackAction))
                } catch (_: Exception) {
                    Toast.makeText(this, "This settings screen is unavailable on this device", Toast.LENGTH_SHORT).show()
                }
            } else Toast.makeText(this, "This settings screen is unavailable on this device", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showVolumeControl() {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val seek = SeekBar(this).apply {
            this.max = max
            progress = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) audio.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0)
                }
                override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                override fun onStopTrackingTouch(bar: SeekBar?) = Unit
            })
        }
        AlertDialog.Builder(this).setTitle("Media volume").setView(seek).setPositiveButton("Done", null).show()
    }

    private fun chooseTileSize(label: String) {
        val key = "tile_large_$label"
        val large = prefs.getBoolean(key, true)
        AlertDialog.Builder(this).setTitle(label)
            .setItems(arrayOf("Small tile", "Large tile")) { _, which ->
                prefs.edit().putBoolean(key, which == 1).apply()
                if (overlay != null) {
                    closeOverlay()
                    handler.postDelayed({ showControlPanel() }, 170)
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showHomeSettings() {
        val options = arrayOf(
            "Themed icons: ${if (prefs.getBoolean("themed_icons", false)) "On" else "Off"}",
            "Hide app names: ${if (prefs.getBoolean("hide_names", false)) "On" else "Off"}",
            "Home grid: ${prefs.getInt("columns", 4)} columns",
            "Wallpaper",
            "Manage folders"
        )
        AlertDialog.Builder(this).setTitle("Home settings").setItems(options) { _, which ->
            when (which) {
                0 -> prefs.edit().putBoolean("themed_icons", !prefs.getBoolean("themed_icons", false)).apply()
                1 -> prefs.edit().putBoolean("hide_names", !prefs.getBoolean("hide_names", false)).apply()
                2 -> {
                    val current = prefs.getInt("columns", 4)
                    prefs.edit().putInt("columns", if (current == 4) 5 else 4).apply()
                }
                3 -> openSystem(Intent.ACTION_SET_WALLPAPER)
                4 -> manageFolders()
            }
            if (which in 0..2) buildHome()
        }.show()
    }

    private fun manageFolders() {
        val folders = readFolders()
        AlertDialog.Builder(this).setTitle("Folders")
            .setItems((listOf("Create folder…") + folders.map { "${it.name}  ·  ${it.packages.size} apps" }).toTypedArray()) { _, which ->
                if (which == 0) createFolder() else showFolderActions(folders[which - 1])
            }.setNegativeButton("Done", null).show()
    }

    private fun createFolder() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val name = EditText(this).apply { hint = "Folder name"; setSingleLine(true) }
        content.addView(name)
        val existing = (readDock().toSet() + readFolders().flatMap { it.packages }).toSet()
        val availableApps = apps.filter { it.packageName !in existing }
        val appNames = availableApps.map { it.label }.toTypedArray()
        val chosen = BooleanArray(availableApps.size)
        val dialog = AlertDialog.Builder(this).setTitle("Create folder")
            .setView(content)
            .setMultiChoiceItems(appNames, chosen) { _, which, checked -> chosen[which] = checked }
            .setPositiveButton("Create", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val selected = availableApps.filterIndexed { index, _ -> chosen[index] }.take(9).map { it.packageName }.toMutableList()
                if (selected.isEmpty()) {
                    Toast.makeText(this, "Choose at least one app", Toast.LENGTH_SHORT).show()
                } else {
                    val title = name.text.toString().trim().ifEmpty { "Folder" }
                    val folders = readFolders()
                    folders.add(AppFolder(title, selected))
                    saveFolders(folders)
                    dialog.dismiss()
                    buildHome()
                }
            }
        }
        dialog.show()
    }

    private fun showFolder(folder: AppFolder) {
        val dialog = Dialog(this)
        val grid = GridLayout(this).apply {
            columnCount = 3
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        folder.packages.take(9).mapNotNull { pkg -> apps.find { it.packageName == pkg } }.forEach { app ->
            grid.addView(appView(app, false), GridLayout.LayoutParams().apply {
                width = dp(94)
                height = dp(92)
            })
        }
        dialog.setContentView(grid)
        dialog.window?.setBackgroundDrawable(rounded(Color.rgb(34, 43, 37), 24))
        dialog.window?.setLayout(dp(310), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.setTitle(folder.name)
        dialog.show()
        dialog.window?.setLayout(dp(310), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showFolderActions(folder: AppFolder) {
        AlertDialog.Builder(this).setTitle(folder.name)
            .setItems(arrayOf("Rename", "Delete")) { _, which ->
                val folders = readFolders()
                val index = folders.indexOfFirst { it.name == folder.name && it.packages == folder.packages }
                if (index < 0) return@setItems
                if (which == 1) {
                    folders.removeAt(index)
                    saveFolders(folders)
                    buildHome()
                } else {
                    val input = EditText(this).apply { setText(folder.name); setSingleLine(true) }
                    AlertDialog.Builder(this).setTitle("Rename folder").setView(input)
                        .setPositiveButton("Save") { _, _ ->
                            folders[index] = folders[index].copy(name = input.text.toString().trim().ifEmpty { folder.name })
                            saveFolders(folders)
                            buildHome()
                        }.setNegativeButton("Cancel", null).show()
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showAppActions(app: LauncherApp) {
        val isDocked = app.packageName in readDock()
        val options = mutableListOf(if (isDocked) "Remove from dock" else "Add to dock")
        options += "App info"
        if (app.packageName != packageName) options += "Uninstall"
        AlertDialog.Builder(this).setTitle(app.label).setItems(options.toTypedArray()) { _, which ->
            when {
                which == 0 -> {
                    val dock = readDock().toMutableList()
                    if (isDocked) dock.remove(app.packageName)
                    else if (dock.size < 4) dock.add(app.packageName)
                    else Toast.makeText(this, "The dock holds up to four apps", Toast.LENGTH_SHORT).show()
                    saveDock(dock)
                    buildHome()
                }
                options[which] == "App info" -> openSystemAppInfo(app)
                options[which] == "Uninstall" -> {
                    try {
                        startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}")))
                    } catch (_: Exception) {
                        Toast.makeText(this, "Uninstall is unavailable for this app", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }.show()
    }

    private fun openSystemAppInfo(app: LauncherApp) {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}")))
        } catch (_: Exception) {
            Toast.makeText(this, "App info is unavailable", Toast.LENGTH_SHORT).show()
        }
    }

    private fun chooseDockApp() {
        val dock = readDock()
        val choices = apps.filter { it.packageName !in dock }
        if (choices.isEmpty()) return
        AlertDialog.Builder(this).setTitle("Add to dock")
            .setItems(choices.map { it.label }.toTypedArray()) { _, which ->
                val updated = readDock().toMutableList()
                if (updated.size < 4) updated.add(choices[which].packageName)
                saveDock(updated)
                buildHome()
            }.show()
    }

    private fun readDock(): List<String> = prefs.getString("dock", null)
        ?.split('|')?.filter { it.isNotBlank() } ?: apps.take(4).map { it.packageName }

    private fun saveDock(packages: List<String>) {
        prefs.edit().putString("dock", packages.distinct().take(4).joinToString("|")).apply()
    }

    private fun readFolders(): MutableList<AppFolder> {
        val json = prefs.getString("folders", null) ?: return mutableListOf()
        return try {
            val array = JSONArray(json)
            MutableList(array.length()) { index ->
                val item = array.getJSONObject(index)
                val packageArray = item.getJSONArray("packages")
                AppFolder(item.getString("name"), MutableList(packageArray.length()) { packageArray.getString(it) })
            }
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    private fun saveFolders(folders: List<AppFolder>) {
        val array = JSONArray()
        folders.forEach { folder ->
            array.put(JSONObject().put("name", folder.name).put("packages", JSONArray(folder.packages)))
        }
        prefs.edit().putString("folders", array.toString()).apply()
    }

    private fun launchApp(app: LauncherApp) {
        val intent = packageManager.getLaunchIntentForPackage(app.packageName)
        if (intent != null) startActivity(intent)
        else Toast.makeText(this, "This app cannot be launched", Toast.LENGTH_SHORT).show()
    }

    private fun textView(text: String, size: Float, color: Int) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun centeredWrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        gravity = Gravity.CENTER_HORIZONTAL
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}
