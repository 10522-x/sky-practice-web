package com.skypractice.overlay

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.skypractice.overlay.overlay.OverlayService

class MainActivity : Activity() {
    private lateinit var permissionStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildContent())
        requestNotificationPermission()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionStatus()
    }

    private fun buildContent(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(28), dp(24), dp(28))
            setBackgroundColor(Color.rgb(243, 241, 237))
        }

        root.addView(TextView(this).apply {
            text = "光遇练琴悬浮助手"
            textSize = 28f
            setTextColor(Color.rgb(24, 44, 44))
            setTypeface(typeface, Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "在游戏琴键上显示下一步提示，不自动点击，也不读取游戏触摸。"
            textSize = 15f
            setTextColor(Color.rgb(78, 91, 90))
            setPadding(0, dp(8), 0, dp(24))
        })

        permissionStatus = TextView(this).apply {
            textSize = 14f
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        root.addView(permissionStatus, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        root.addView(actionButton("授权悬浮窗") { openOverlayPermission() }, marginTop = 14)
        root.addView(actionButton("开始悬浮并校准", primary = true) { startOverlay() }, marginTop = 10)
        root.addView(actionButton("停止悬浮窗") {
            startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_STOP))
        }, marginTop = 10)
        root.addView(actionButton("管理曲目") { startActivity(Intent(this, SongManagerActivity::class.java)) }, marginTop = 10)

        root.addView(sectionTitle("使用顺序"), marginTop = 30)
        root.addView(bodyText("1. 授予悬浮窗权限。\n2. 横屏进入游戏并打开乐器。\n3. 启动悬浮窗，把 3×5 网格对齐游戏琴键。\n4. 点击“锁定布局”，此后琴键区域触摸会穿透到游戏。\n5. 从曲库选择或导入曲目开始练习。"))

        root.addView(sectionTitle("当前原型边界"), marginTop = 24)
        root.addView(bodyText("支持管理内置曲目和导入 15 键 TXT/JSON 曲谱。高亮表示“现在应该按的键”，不会判断实际是否按对。校准位置会按当前屏幕方向保存。"))

        return ScrollView(this).apply { addView(root) }
    }

    private fun LinearLayout.addView(view: View, marginTop: Int) {
        addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(marginTop)
        })
    }

    private fun actionButton(label: String, primary: Boolean = false, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 16f
            isAllCaps = false
            minHeight = dp(52)
            setTextColor(if (primary) Color.WHITE else Color.rgb(24, 75, 72))
            background = rounded(if (primary) Color.rgb(25, 137, 128) else Color.WHITE, 8f, Color.rgb(201, 211, 208))
            setOnClickListener { onClick() }
        }

    private fun sectionTitle(label: String) = TextView(this).apply {
        text = label
        textSize = 18f
        setTextColor(Color.rgb(24, 44, 44))
        setTypeface(typeface, Typeface.BOLD)
    }

    private fun bodyText(value: String) = TextView(this).apply {
        text = value
        textSize = 15f
        setTextColor(Color.rgb(74, 82, 81))
        setLineSpacing(0f, 1.35f)
        setPadding(0, dp(8), 0, 0)
    }

    private fun updatePermissionStatus() {
        val granted = Settings.canDrawOverlays(this)
        permissionStatus.text = if (granted) "悬浮窗权限已开启" else "需要开启“显示在其他应用上层”权限"
        permissionStatus.setTextColor(if (granted) Color.rgb(13, 105, 91) else Color.rgb(153, 74, 28))
        permissionStatus.background = rounded(
            if (granted) Color.rgb(221, 242, 235) else Color.rgb(250, 232, 216),
            8f
        )
    }

    private fun openOverlayPermission() {
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
    }

    private fun startOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            openOverlayPermission()
            return
        }
        val intent = Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_START)
        startForegroundService(intent)
        moveTaskToBack(true)
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 42)
        }
    }

    private fun rounded(fill: Int, radiusDp: Float, stroke: Int? = null) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fill)
        cornerRadius = dp(radiusDp.toInt()).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
