package com.pixelpulse.app

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

class IslandOverlayService : Service() {
    private lateinit var windowManager: WindowManager
    private var islandView: LinearLayout? = null
    private var expanded = false

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (islandView == null) showIsland()
        return START_NOT_STICKY
    }

    private fun showIsland() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(10), dp(18), dp(10))
            background = roundedBackground(Color.rgb(31, 34, 42), 40f)
            elevation = dp(8).toFloat()
        }

        val title = TextView(this).apply {
            text = "♫     Pixel Pulse     •••"
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
        }
        container.addView(title)

        val details = TextView(this).apply {
            text = "Material You • Prototype"
            setTextColor(Color.rgb(205, 210, 232))
            textSize = 12f
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }
        container.addView(details)

        container.setOnClickListener {
            expanded = !expanded
            details.visibility = if (expanded) View.VISIBLE else View.GONE
            container.background = roundedBackground(
                if (expanded) Color.rgb(48, 52, 64) else Color.rgb(31, 34, 42),
                if (expanded) 28f else 40f
            )
            val params = container.layoutParams as? WindowManager.LayoutParams
            if (params != null) {
                params.width = if (expanded) dp(280) else dp(190)
                windowManager.updateViewLayout(container, params)
            }
        }

        val params = WindowManager.LayoutParams(
            dp(190),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(8)
        }

        windowManager.addView(container, params)
        islandView = container
    }

    private fun roundedBackground(color: Int, radiusDp: Float): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp.toInt()).toFloat()
            setStroke(dp(1), Color.argb(35, 255, 255, 255))
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        islandView?.let {
            if (it.isAttachedToWindow) windowManager.removeView(it)
        }
        islandView = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
