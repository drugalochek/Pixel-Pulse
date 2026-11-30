package com.pixelpulse.app

import android.animation.ValueAnimator
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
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
        islandView?.let { windowManager.removeView(it) }
        islandView = null
        expanded = false
        showIsland()
        return START_NOT_STICKY
    }

    private fun showIsland() {
        val prefs = getSharedPreferences("pixel_pulse", MODE_PRIVATE)
        val baseWidth = prefs.getFloat("width", 190f).toInt()
        val radius = prefs.getFloat("radius", 36f)
        val top = prefs.getFloat("top", 0f).toInt()
        val opacity = prefs.getFloat("opacity", 0.98f)
        val animationDuration = prefs.getFloat("speed", 220f).toLong()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(10), dp(18), dp(10))
            background = roundedBackground(radius)
            alpha = opacity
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
            text = "Material You  •  Prototype"
            setTextColor(Color.LTGRAY)
            textSize = 12f
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }
        container.addView(details)

        container.setOnClickListener {
            expanded = !expanded
            details.visibility = if (expanded) View.VISIBLE else View.GONE
            val targetWidth = dp(if (expanded) baseWidth + 90 else baseWidth)
            animateWidth(container, targetWidth, animationDuration)
        }

        val params = WindowManager.LayoutParams(
            dp(baseWidth),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(top)
        }

        windowManager.addView(container, params)
        islandView = container
    }

    private fun animateWidth(view: View, targetWidth: Int, duration: Long) {
        val params = view.layoutParams as WindowManager.LayoutParams
        val startWidth = params.width
        ValueAnimator.ofInt(startWidth, targetWidth).apply {
            this.duration = duration.coerceIn(80L, 800L)
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { animator ->
                params.width = animator.animatedValue as Int
                windowManager.updateViewLayout(view, params)
            }
            start()
        }
    }

    private fun roundedBackground(radiusDp: Float): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.BLACK)
            cornerRadius = dp(radiusDp.toInt()).toFloat()
            setStroke(dp(1), Color.argb(28, 255, 255, 255))
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        islandView?.let {
            if (it.isAttachedToWindow) windowManager.removeView(it)
        }
        islandView = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
