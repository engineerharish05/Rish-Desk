package com.rishdeskdroid.app.desktop

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.runtime.snapshotFlow
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/** The phone's screen as a trackpad and keyboard for the external display. */
class TrackpadActivity : ComponentActivity() {

    private lateinit var pad: View
    private lateinit var status: TextView
    private lateinit var typing: EditText
    private lateinit var gestures: TrackpadGestures
    private var dimmed = false

    private val hold = Runnable { handle(gestures.holdElapsed(android.os.SystemClock.uptimeMillis())) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DesktopController.init(this)
        gestures = TrackpadGestures(ViewConfiguration.get(this).scaledTouchSlop.toFloat())
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(buildViews())
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        lifecycleScope.launch {
            snapshotFlow { Triple(DesktopController.display?.displayId, ShizukuBridge.state, DesktopController.mode) }
                .collect { updateStatus() }
        }
    }

    override fun onResume() {
        super.onResume()
        // The user may be returning from a permission screen
        ShizukuBridge.refresh()
        DesktopController.refreshDisplay()
        updateStatus()
    }

    override fun onPause() {
        pad.removeCallbacks(hold)
        handle(gestures.cancel())
        super.onPause()
    }

    override fun onDestroy() {
        if (isFinishing) DesktopController.hidePointer()
        super.onDestroy()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun buildViews(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            view.setPadding(dp(8) + safe.left, dp(8) + safe.top, dp(8) + safe.right, dp(8) + safe.bottom)
            insets
        }

        status = TextView(this).apply {
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        root.addView(status)

        pad = View(this).apply {
            setBackgroundColor(Color.rgb(18, 18, 24))
            contentDescription = "Trackpad. Tap to click, two fingers to scroll, hold then move to drag."
            setOnTouchListener { view, event -> onPad(view, event) }
        }
        root.addView(pad, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        typing = EditText(this).apply {
            hint = "Type here to send to the big screen"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            visibility = View.GONE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, _, _ ->
                DesktopController.tapKey(KeyEvent.KEYCODE_ENTER)
                true
            }
        }
        typing.addTextChangedListener(object : TextWatcher {
            private var sent = ""
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                // Send only the difference, so corrections become backspaces
                val now = s?.toString().orEmpty()
                val common = now.commonPrefixWith(sent).length
                repeat(sent.length - common) { DesktopController.tapKey(KeyEvent.KEYCODE_DEL) }
                val added = now.substring(common)
                sent = now
                if (added.isNotEmpty() && !DesktopController.typeText(added)) {
                    Toast.makeText(
                        this@TrackpadActivity,
                        "Typing from the phone needs Shizuku and supports English characters only",
                        Toast.LENGTH_SHORT,
                    ).show()
                    // Take the untypeable text back out, so a later backspace does not delete real text
                    sent = now.substring(0, common)
                    s?.delete(common, s.length)
                }
            }
        })
        root.addView(typing)

        val bar = LinearLayout(this)
        fun button(label: String, onClick: () -> Unit) {
            bar.addView(
                Button(this).apply {
                    text = label
                    isAllCaps = false
                    textSize = 12f
                    minWidth = 0
                    minimumWidth = 0
                    setOnClickListener { onClick() }
                },
                LinearLayout.LayoutParams(0, dp(52), 1f),
            )
        }
        button("Back") { DesktopController.back() }
        button("Desktop") { DesktopController.showDesktop(this) }
        button("Keyboard") { toggleKeyboard() }
        button("Dim") { toggleDim() }
        button("Setup") { openSetup() }
        button("Exit") { finish() }
        root.addView(bar)
        return root
    }

    private fun onPad(view: View, event: MotionEvent): Boolean {
        val lifted = if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) event.actionIndex else -1
        var x = 0f
        var y = 0f
        var count = 0
        for (i in 0 until event.pointerCount) {
            if (i == lifted) continue
            x += event.getX(i)
            y += event.getY(i)
            count++
        }
        x /= count.coerceAtLeast(1)
        y /= count.coerceAtLeast(1)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gestures.down(x, y, event.eventTime)
                view.postDelayed(hold, 450)
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> gestures.fingersChanged(count, x, y)
            MotionEvent.ACTION_MOVE -> handle(gestures.move(x, y))
            MotionEvent.ACTION_UP -> {
                view.removeCallbacks(hold)
                handle(gestures.up(event.eventTime))
                DesktopController.release()
                view.performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                view.removeCallbacks(hold)
                handle(gestures.cancel())
                DesktopController.release()
            }
        }
        return true
    }

    private fun handle(action: PadAction?) {
        if (action == null) return
        if (action == PadAction.DragStart) pad.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        DesktopController.perform(action)
    }

    /**
     * Touching the phone gives it keyboard focus, so an OTG or Bluetooth keyboard types here.
     * Pass those keys on to the big screen.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val system = event.keyCode in setOf(
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_APP_SWITCH,
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_POWER,
        )
        val hardware = event.device?.isVirtual == false
        if (hardware && !system) {
            if (event.isMetaPressed && event.keyCode == KeyEvent.KEYCODE_D) {
                if (event.action == KeyEvent.ACTION_DOWN) DesktopController.showDesktop(this)
                return true
            }
            if (DesktopController.sendKey(event)) return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun toggleKeyboard() {
        val manager = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        if (typing.visibility == View.VISIBLE) {
            manager.hideSoftInputFromWindow(typing.windowToken, 0)
            typing.visibility = View.GONE
        } else {
            typing.visibility = View.VISIBLE
            typing.requestFocus()
            typing.post { manager.showSoftInput(typing, InputMethodManager.SHOW_IMPLICIT) }
        }
    }

    private fun toggleDim() {
        dimmed = !dimmed
        window.attributes = window.attributes.apply {
            screenBrightness = if (dimmed) 0.01f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
    }

    private fun openSetup() {
        when {
            ShizukuBridge.state == ShizukuState.NEEDS_PERMISSION -> ShizukuBridge.requestPermission()
            DesktopController.mode == PointerMode.SHIZUKU && !Settings.canDrawOverlays(this) ->
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            DesktopController.display == null -> openCastSettings(this)
            else -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    }

    private fun updateStatus() {
        status.text = when {
            DesktopController.display == null ->
                "No external screen. Tap Setup to connect a wireless display."
            DesktopController.mode == PointerMode.SHIZUKU -> "Connected · full trackpad (Shizuku)"
            DesktopController.mode == PointerMode.ACCESSIBILITY ->
                "Connected · basic trackpad. Start Shizuku for typing and smooth dragging."
            ShizukuBridge.state == ShizukuState.NEEDS_PERMISSION -> "Tap Setup to allow Shizuku."
            ShizukuBridge.state == ShizukuState.CONNECTING -> "Connecting to Shizuku…"
            else -> "Trackpad is off. Start the Shizuku app, or tap Setup and turn on RishDesk accessibility."
        }
    }
}
