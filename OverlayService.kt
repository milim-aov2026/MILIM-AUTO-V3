package vn.milim.auto

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class OverlayService : Service() {
    private lateinit var wm: WindowManager
    private var root: LinearLayout? = null
    private var expanded = false
    private lateinit var params: WindowManager.LayoutParams

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; x = 16; y = 220 }
        showBubble()
    }

    private fun showBubble() {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14, 10, 14, 10)
            background = GradientDrawable().apply {
                setColor(Color.rgb(24, 19, 43))
                cornerRadius = 28f
                setStroke(2, Color.rgb(174, 122, 255))
            }
        }
        val title = TextView(this).apply {
            text = if (expanded) "MILIM AUTO V3  ▾" else "MILIM"
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(10, 8, 10, 8)
            setOnClickListener { expanded = !expanded; refreshPanel() }
        }
        panel.addView(title)
        if (expanded) {
            val prefs = getSharedPreferences("milim_v3", MODE_PRIVATE)
            val users = (prefs.getString("users", "") ?: "").lines().filter { it.isNotBlank() }
            val statuses = (prefs.getString("statuses", "") ?: "").lines()
            val selected = prefs.getString("selected_user", "Chưa chọn") ?: "Chưa chọn"
            val done = statuses.count { it == "Hoàn thành" }
            val info = TextView(this).apply {
                text = "Đang chọn: $selected\nTổng: ${users.size} • Xong: $done"
                textSize = 12f
                setTextColor(Color.LTGRAY)
                setPadding(8, 4, 8, 8)
            }
            panel.addView(info)
            panel.addView(actionButton("Mở MILIM") {
                val i = packageManager.getLaunchIntentForPackage(packageName)
                i?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (i != null) startActivity(i)
            })
            panel.addView(actionButton("Thu gọn") { expanded = false; refreshPanel() })
            panel.addView(actionButton("Tắt cửa sổ nổi") { stopSelf() })
        }
        root = panel
        wm.addView(panel, params)
    }

    private fun actionButton(text: String, action: () -> Unit) = Button(this).apply {
        this.text = text
        textSize = 11f
        isAllCaps = false
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.rgb(75, 48, 116))
        setOnClickListener { action() }
    }

    private fun refreshPanel() {
        root?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        root = null
        showBubble()
    }

    override fun onDestroy() {
        root?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        root = null
        isRunning = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object { @Volatile var isRunning: Boolean = false }
}
