package com.hereliesaz.admin

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout

class PhotoMacroOverlayService : Service() {
    private lateinit var windowManager: WindowManager
    private var panel: LinearLayout? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 8, 12, 8)
            setBackgroundColor(0xEE000000.toInt())
        }
        controls.addView(Button(this).apply {
            text = "pause / resume"
            setOnClickListener { sendBroadcast(Intent(PhotoMacroAccessibilityService.ACTION_PAUSE).setPackage(packageName)) }
        })
        controls.addView(Button(this).apply {
            text = "stop macro"
            setOnClickListener {
                sendBroadcast(Intent(PhotoMacroAccessibilityService.ACTION_STOP).setPackage(packageName))
                stopSelf()
            }
        })
        controls.setOnTouchListener { view, event ->
            val params = view.layoutParams as? WindowManager.LayoutParams ?: return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    view.setTag(R.id.overlay_touch_x, event.rawX - params.x)
                    view.setTag(R.id.overlay_touch_y, event.rawY - params.y)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = (event.rawX - (view.getTag(R.id.overlay_touch_x) as Float)).toInt()
                    params.y = (event.rawY - (view.getTag(R.id.overlay_touch_y) as Float)).toInt()
                    windowManager.updateViewLayout(view, params)
                    true
                }
                else -> false
            }
        }
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.END; x = 24; y = 160 }
        windowManager.addView(controls, params)
        panel = controls
    }

    override fun onDestroy() {
        panel?.let { runCatching { windowManager.removeView(it) } }
        panel = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
