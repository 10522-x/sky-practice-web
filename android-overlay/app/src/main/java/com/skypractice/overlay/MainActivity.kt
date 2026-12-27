package com.skypractice.overlay

import android.Manifest
import android.annotation.SuppressLint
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
import com.skypractice.overlay.player.SongRepository

@SuppressLint("SetTextI18n")
class MainActivity : Activity() {
    private lateinit var permissionStatus: TextView
    private lateinit var librarySummary: TextView
    private lateinit var repository: SongRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = SongRepository(this)
        setContentView(buildContent())
        requestNotificationPermission()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionStatus()
        updateLibrarySummary()
    }

    private fun buildContent(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(28))
            setBackgroundColor(Color.rgb(244, 246, 244))
        }

        // Cozy hero header
        root.addView(TextView(this).apply {
            text = "云间练琴"
            textSize = 30f
            setTextColor(Color.rgb(20, 42, 46))
            setTypeface(typeface, Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "光遇 15 键悬浮提示 + 离线虚拟琴房 · 零自动点击、安心手弹"
            textSize = 14f
            setTextColor(Color.rgb(86, 102, 104))
            setPadding(0, dp(6), 0, dp(16))
        })

        // Permission status badge (tappable to jump straight to settings)
        permissionStatus = TextView(this).apply {
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setOnClickListener { openOverlayPermission() }
        }
        root.addView(
            permissionStatus,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        // Primary CTA: Start Floating Overlay + subtle stop button
        val overlayRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        overlayRow.addView(
            actionButton("开始悬浮练琴", primary = true) { startOverlay() },
            LinearLayout.LayoutParams(0, dp(54), 1f).apply { marginEnd = dp(8) }
        )
        overlayRow.addView(
            actionButton("停止", subtle = true) {
                startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_STOP))
            },
            LinearLayout.LayoutParams(dp(74), dp(54))
        )
        root.addView(overlayRow, marginTop = 14)

        // Hero Action 2: Standalone Offline Virtual Practice Room (0ms Wait-Mode!)
        root.addView(
            heroCard(
                title = "免进游戏 · 虚拟琴房",
                subtitle = "15 键离线钢琴/竖琴/卡林巴真音 · 支持「弹对才走」零延迟跟练",
                accentBg = Color.rgb(225, 244, 241),
                accentStroke = Color.rgb(122, 204, 194),
                titleColor = Color.rgb(16, 78, 76)
            ) {
                startActivity(Intent(this, VirtualPadActivity::class.java))
            },
            marginTop = 12
        )

        // Hero Action 3: Quick Paste Wild Text Sheet / SPZ1 Share Code
        root.addView(
            heroCard(
                title = "粘贴文字谱 / 分享码",
                subtitle = "直接粘贴小红书数字简谱、A1~C5、键盘谱或 SPZ1 口令，支持试听与一键变调",
                accentBg = Color.rgb(253, 244, 228),
                accentStroke = Color.rgb(232, 194, 128),
                titleColor = Color.rgb(124, 72, 20)
            ) {
                startActivity(
                    Intent(this, SongManagerActivity::class.java)
                        .putExtra(SongManagerActivity.EXTRA_OPEN_PASTE, true)
                )
            },
            marginTop = 10
        )

        // Hero Action 4: Song Library Manager
        val libraryCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = rounded(Color.WHITE, 12f, Color.rgb(209, 219, 217))
            setOnClickListener { startActivity(Intent(this@MainActivity, SongManagerActivity::class.java)) }
        }
        libraryCard.addView(TextView(this).apply {
            text = "曲库管理"
            textSize = 16.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.rgb(24, 48, 50))
        })
        librarySummary = TextView(this).apply {
            text = "管理内置曲谱、导入文件、复制 SPZ1 分享码与备份"
            textSize = 13f
            setTextColor(Color.rgb(92, 106, 106))
            setPadding(0, dp(4), 0, 0)
        }
        libraryCard.addView(librarySummary)
        root.addView(libraryCard, marginTop = 10)

        // Concise cozy tips card
        val tipsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = rounded(Color.rgb(236, 240, 239), 12f)
        }
        tipsCard.addView(TextView(this).apply {
            text = "快速上手"
            textSize = 14.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.rgb(34, 58, 60))
        })
        tipsCard.addView(TextView(this).apply {
            text = "1. 横屏打开光遇乐器，点「开始悬浮练琴」拖动网格对齐 15 个琴键。\n" +
                "2. 点「✓ 锁定并练琴」，琴键区自动穿透点击到游戏；点 ⚙ 可随时调速、设 AB 循环、切缩圈/瀑布流与音色。\n" +
                "3. 平时不方便开游戏时，直接进「虚拟琴房」开「弹对才走」练熟指法！"
            textSize = 13f
            setTextColor(Color.rgb(78, 92, 92))
            setLineSpacing(0f, 1.38f)
            setPadding(0, dp(6), 0, 0)
        })
        root.addView(tipsCard, marginTop = 16)

        return ScrollView(this).apply { addView(root) }
    }

    private fun heroCard(
        title: String,
        subtitle: String,
        accentBg: Int,
        accentStroke: Int,
        titleColor: Int,
        onClick: () -> Unit
    ): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = rounded(accentBg, 12f, accentStroke)
        setOnClickListener { onClick() }
        addView(TextView(this@MainActivity).apply {
            text = title
            textSize = 16.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(titleColor)
        })
        addView(TextView(this@MainActivity).apply {
            text = subtitle
            textSize = 13f
            setTextColor(Color.rgb(74, 88, 90))
            setLineSpacing(0f, 1.25f)
            setPadding(0, dp(4), 0, 0)
        })
    }

    private fun LinearLayout.addView(view: View, marginTop: Int) {
        addView(
            view,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(marginTop)
            }
        )
    }

    private fun actionButton(
        label: String,
        primary: Boolean = false,
        subtle: Boolean = false,
        onClick: () -> Unit
    ): Button = Button(this).apply {
        text = label
        textSize = if (primary) 16.5f else 14.5f
        isAllCaps = false
        setTypeface(typeface, if (primary) Typeface.BOLD else Typeface.NORMAL)
        setTextColor(
            when {
                primary -> Color.WHITE
                subtle -> Color.rgb(122, 68, 68)
                else -> Color.rgb(24, 75, 72)
            }
        )
        background = rounded(
            when {
                primary -> Color.rgb(22, 138, 130)
                subtle -> Color.rgb(248, 236, 236)
                else -> Color.WHITE
            },
            12f,
            if (primary) null else Color.rgb(212, 218, 216)
        )
        setOnClickListener { onClick() }
    }

    private fun updatePermissionStatus() {
        val granted = Settings.canDrawOverlays(this)
        permissionStatus.text = if (granted) {
            "✓ 悬浮窗权限已就绪（点击可管理权限）"
        } else {
            "⚠ 需要开启「显示在其他应用上层」权限（点击去授权）"
        }
        permissionStatus.setTextColor(if (granted) Color.rgb(14, 108, 92) else Color.rgb(156, 76, 24))
        permissionStatus.background = rounded(
            if (granted) Color.rgb(222, 244, 236) else Color.rgb(252, 234, 216),
            10f,
            if (granted) Color.rgb(148, 212, 194) else Color.rgb(236, 186, 140)
        )
    }

    private fun updateLibrarySummary() {
        val all = repository.visibleSongs()
        val mine = all.count { it.imported }
        val builtIn = all.size - mine
        val warn = if (repository.libraryUnreadable) " · ⚠ 检测到曲库文件异常（只读保护）" else ""
        librarySummary.text = "我的谱 $mine 首 · 内置 $builtIn 首 · 导入文件 / 复制分享码 / 备份$warn"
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
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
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
