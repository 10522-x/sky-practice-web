package com.skypractice.overlay.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.skypractice.overlay.MainActivity
import com.skypractice.overlay.R
import com.skypractice.overlay.SongManagerActivity
import com.skypractice.overlay.player.DifficultyMode
import com.skypractice.overlay.player.PlaybackEngine
import com.skypractice.overlay.player.PracticeSong
import com.skypractice.overlay.player.SkyAudioSynth
import com.skypractice.overlay.player.SkyInstrument
import com.skypractice.overlay.player.SongRepository
import kotlin.math.max
import kotlin.math.min

class OverlayService : Service() {
    companion object {
        const val ACTION_START = "com.skypractice.overlay.START"
        const val ACTION_STOP = "com.skypractice.overlay.STOP"
        const val ACTION_SUSPEND_TOOLS = "com.skypractice.overlay.SUSPEND_TOOLS"
        const val ACTION_RESUME_TOOLS = "com.skypractice.overlay.RESUME_TOOLS"
        const val EXTRA_SONG_ID = "song_id"
        private const val CHANNEL_ID = "practice_overlay"
        private const val NOTIFICATION_ID = 1107
        private const val OVERLAY_PRELIGHT_MS = 650.0
    }

    private lateinit var windowManager: WindowManager
    private lateinit var songs: List<PracticeSong>
    private lateinit var engine: PlaybackEngine
    private lateinit var songRepository: SongRepository
    private lateinit var audioSynth: SkyAudioSynth

    private var currentSongId: String? = null
    private val handler = Handler(Looper.getMainLooper())
    private val preferences by lazy { getSharedPreferences("overlay_layout", MODE_PRIVATE) }

    private var keyView: KeyGuideView? = null
    private var scoreView: ScoreView? = null
    private var controlView: ControlPanelView? = null
    private var songPickerView: SongPickerView? = null
    private var keyParams: WindowManager.LayoutParams? = null
    private var scoreParams: WindowManager.LayoutParams? = null
    private var controlParams: WindowManager.LayoutParams? = null
    private var songPickerParams: WindowManager.LayoutParams? = null

    private var calibrating = true
    private var scoreVisible = true
    private var scoreAttached = false
    private var controlEditorExpanded = true
    private var controlDrawerOpen = false
    private var controlLarge = false
    private var managerActive = false

    // Cozy customization state (persisted across restarts & configuration changes)
    private var visualMode = VisualMode.APPROACH
    private var skin = OverlaySkin.STARLIGHT
    private var labelMode = KeyLabelMode.SOLFEGE
    private var instrument = SkyInstrument.OFF
    private var transpose = 0
    private var countdownEnabled = false
    private var showPrelight = false
    private var difficultyMode = DifficultyMode.FULL

    // Choreographer frame ticker — STOPS completely when paused & no countdown (zero idle CPU/battery!)
    private var tickerRunning = false
    private var lastFrameTimeNanos = 0L
    private var lastCountdownBeat = 0

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!tickerRunning) return
            val deltaMs = if (lastFrameTimeNanos == 0L) 0.0 else (frameTimeNanos - lastFrameTimeNanos) / 1_000_000.0
            lastFrameTimeNanos = frameTimeNanos

            val frame = engine.advance(deltaMs.coerceAtMost(100.0))
            if (frame.countdownBeat != lastCountdownBeat) {
                if (frame.countdownBeat > 0) {
                    audioSynth.playMetronome(accent = frame.countdownBeat == 1)
                }
                lastCountdownBeat = frame.countdownBeat
            }
            if (frame.triggeredKeys.isNotEmpty()) {
                audioSynth.playKeys(frame.triggeredKeys)
            }
            renderFrameToViews(frame)

            if (engine.playing || engine.countdownRemainingMs > 0.0) {
                Choreographer.getInstance().postFrameCallback(this)
            } else {
                tickerRunning = false
                lastFrameTimeNanos = 0L
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        songRepository = SongRepository(this)
        songs = songRepository.visibleSongs()
        loadSavedSettings()
        audioSynth = SkyAudioSynth(initialInstrument = instrument, initialTranspose = transpose)
        engine = createEngine(songs.firstOrNull()?.events.orEmpty())
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_SUSPEND_TOOLS) {
            managerActive = true
            pausePlayback()
            setToolsVisible(false)
            return START_STICKY
        }
        if (intent?.action == ACTION_RESUME_TOOLS) {
            reloadSongs()
            managerActive = false
            setToolsVisible(true)
            return START_STICKY
        }
        startForeground(NOTIFICATION_ID, buildNotification())
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        val requestedSongId = intent?.getStringExtra(EXTRA_SONG_ID)
        if (requestedSongId != null) {
            songs = songRepository.visibleSongs()
            if (songs.any { it.id == requestedSongId }) {
                preferences.edit().putString("selected_song_id", requestedSongId).remove("selected_song").apply()
            }
        }

        if (keyView == null) {
            calibrating = true
            createWindows(preservePlayback = false)
            renderCurrentFrame()
        } else {
            if (requestedSongId != null) {
                selectSong(requestedSongId)
            } else {
                setCalibration(true)
            }
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (keyView != null) {
            // Preserve full playback + loop + customization state across screen rotation!
            val savedPos = engine.positionMs
            val savedSpeed = engine.speed
            val savedPlaying = engine.playing
            val savedDiff = engine.difficultyMode
            val savedLoopA = engine.loopStartMs
            val savedLoopB = engine.loopEndMs
            val savedDrawer = controlView?.isDrawerOpen() ?: controlDrawerOpen

            stopTicker()
            removeWindows()
            controlDrawerOpen = savedDrawer
            createWindows(preservePlayback = true)
            engine.restoreState(savedPos, savedSpeed, savedPlaying, savedDiff, savedLoopA, savedLoopB)
            scoreView?.setSong(engine.events, currentSong()?.title ?: "暂无曲目")
            renderCurrentFrame()
            if (savedPlaying) startTicker()
        }
    }

    override fun onDestroy() {
        stopTicker()
        audioSynth.release()
        removeWindows()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startTicker() {
        if (tickerRunning) return
        tickerRunning = true
        lastFrameTimeNanos = 0L
        lastCountdownBeat = 0
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopTicker() {
        if (!tickerRunning) return
        tickerRunning = false
        lastFrameTimeNanos = 0L
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    private fun pausePlayback() {
        engine.pause()
        stopTicker()
        renderCurrentFrame()
    }

    private fun renderCurrentFrame() {
        renderFrameToViews(engine.frame())
    }

    private fun renderFrameToViews(frame: com.skypractice.overlay.player.PlaybackFrame) {
        val waterfall = if (visualMode == VisualMode.WATERFALL) {
            engine.eventsInWindow(frame.positionMs - 300.0, frame.positionMs + KeyGuideView.WATERFALL_LOOKAHEAD_MS)
        } else {
            emptyList()
        }
        val guideFrame = if (showPrelight) {
            frame
        } else {
            frame.copy(upcomingKeys = emptySet(), upcomingWithProgress = emptyMap())
        }
        keyView?.render(guideFrame, waterfall, engine.countdownDurationMs)
        scoreView?.render(frame)
        controlView?.render(frame, calibrating)
    }

    private fun createEngine(events: List<com.skypractice.overlay.player.NoteEvent>): PlaybackEngine {
        return PlaybackEngine(events, prelightMs = OVERLAY_PRELIGHT_MS).apply {
            countdownEnabled = this@OverlayService.countdownEnabled
            setDifficultyMode(this@OverlayService.difficultyMode)
        }
    }

    private fun currentSong(): PracticeSong? = songs.firstOrNull { it.id == currentSongId } ?: songs.firstOrNull()

    private fun loadSavedSettings() {
        visualMode = runCatching { VisualMode.valueOf(preferences.getString("visual_mode", VisualMode.APPROACH.name)!!) }
            .getOrDefault(VisualMode.APPROACH)
        skin = runCatching { OverlaySkin.valueOf(preferences.getString("skin", OverlaySkin.STARLIGHT.name)!!) }
            .getOrDefault(OverlaySkin.STARLIGHT)
        labelMode = runCatching { KeyLabelMode.valueOf(preferences.getString("label_mode", KeyLabelMode.SOLFEGE.name)!!) }
            .getOrDefault(KeyLabelMode.SOLFEGE)
        instrument = runCatching { SkyInstrument.valueOf(preferences.getString("instrument", SkyInstrument.OFF.name)!!) }
            .getOrDefault(SkyInstrument.OFF)
        transpose = preferences.getInt("transpose", 0).coerceIn(0, 11)
        countdownEnabled = preferences.getBoolean("countdown_enabled", false)
        showPrelight = preferences.getBoolean("show_prelight", false)
        difficultyMode = runCatching { DifficultyMode.valueOf(preferences.getString("difficulty_mode", DifficultyMode.FULL.name)!!) }
            .getOrDefault(DifficultyMode.FULL)
    }

    private fun saveSettings() {
        preferences.edit()
            .putString("visual_mode", visualMode.name)
            .putString("skin", skin.name)
            .putString("label_mode", labelMode.name)
            .putString("instrument", instrument.name)
            .putInt("transpose", transpose)
            .putBoolean("countdown_enabled", countdownEnabled)
            .putBoolean("show_prelight", showPrelight)
            .putString("difficulty_mode", difficultyMode.name)
            .apply()
    }

    private fun applyStyleToViews() {
        keyView?.setStyle(visualMode, skin, labelMode, showPrelight)
        scoreView?.setStyle(skin, labelMode)
        controlView?.setSettingsState(
            visualMode,
            skin,
            labelMode,
            instrument,
            transpose,
            countdownEnabled,
            difficultyMode,
            showPrelight
        )
        renderCurrentFrame()
    }

    private fun createWindows(preservePlayback: Boolean) {
        val bounds = screenBounds()
        val screenWidth = bounds.first
        val screenHeight = bounds.second
        val orientationKey = if (screenWidth >= screenHeight) "landscape" else "portrait"
        val compact = resources.configuration.smallestScreenWidthDp < 600
        val initialRect = loadGrid(orientationKey) ?: RectF(0.28f, 0.10f, 0.72f, 0.62f)

        val savedId = currentSongId
            ?: preferences.getString("selected_song_id", null)
            ?: songs.getOrNull(preferences.getInt("selected_song", 0))?.id
        val currentSong = songs.firstOrNull { it.id == savedId } ?: songs.firstOrNull()
        currentSongId = currentSong?.id
        if (!preservePlayback) {
            engine = createEngine(currentSong?.events.orEmpty())
        }
        scoreVisible = preferences.getBoolean("score_visible", true)

        val guide = KeyGuideView(this) { mode, dx, dy, finished -> transformKeyGrid(mode, dx, dy, finished) }
        guide.setCalibrationMode(calibrating)
        guide.setStyle(visualMode, skin, labelMode, showPrelight)
        val keyPadding = dp(KeyGuideView.HANDLE_TOUCH_PADDING_DP)
        val keyLeft = (initialRect.left * screenWidth).toInt()
        val keyTop = (initialRect.top * screenHeight).toInt()
        val keyRight = (initialRect.right * screenWidth).toInt()
        val keyBottom = (initialRect.bottom * screenHeight).toInt()
        // Keep alpha < 0.8f for Android 12+ untrusted touch pass-through!
        val guideParams = overlayParams(
            keyRight - keyLeft + keyPadding * 2,
            keyBottom - keyTop + keyPadding * 2,
            keyFlags(calibrating)
        ).apply {
            x = keyLeft - keyPadding
            y = keyTop - keyPadding
            alpha = 0.72f
        }

        val defaultScoreHeight = if (compact) {
            min((screenHeight * 0.22f).toInt(), dp(96)).coerceAtLeast(dp(78))
        } else {
            min((screenHeight * 0.25f).toInt(), dp(170)).coerceAtLeast(dp(120))
        }
        val defaultScoreWidth = if (compact) {
            min((screenWidth * 0.48f).toInt(), dp(480)).coerceAtLeast(dp(220))
        } else {
            min((screenWidth * 0.56f).toInt(), dp(700)).coerceAtLeast(dp(360))
        }
        val scoreWidth = (preferences.getFloat("score_w_$orientationKey", defaultScoreWidth.toFloat() / screenWidth) * screenWidth)
            .toInt().coerceIn(dp(180), screenWidth - dp(16))
        val scoreHeight = (preferences.getFloat("score_h_$orientationKey", defaultScoreHeight.toFloat() / screenHeight) * screenHeight)
            .toInt().coerceIn(dp(70), screenHeight - dp(16))
        val score = ScoreView(
            this,
            engine.events,
            onMove = { dx, dy, finished -> moveScore(dx, dy, finished) },
            onResize = { dx, dy, finished -> resizeScore(dx, dy, finished) },
            onClose = { setScoreVisible(false) }
        )
        score.setSong(engine.events, currentSong?.title ?: "暂无曲目")
        score.setEditing(calibrating)
        score.setStyle(skin, labelMode)
        val scoreX = preferences.getFloat("score_x_$orientationKey", 0.26f)
        val scoreY = preferences.getFloat("score_y_$orientationKey", 0.72f)
        // Keep alpha < 0.8f for Android 12+ untrusted touch pass-through!
        val scoreLayout = overlayParams(
            scoreWidth,
            scoreHeight,
            scoreFlags(calibrating)
        ).apply {
            x = (scoreX * screenWidth).toInt().coerceIn(0, max(0, screenWidth - scoreWidth))
            y = (scoreY * screenHeight).toInt().coerceIn(0, max(0, screenHeight - scoreHeight))
            alpha = 0.74f
        }

        controlLarge = preferences.getBoolean("control_large", false)
        val controlWidth = controlWidth(compact, locked = !calibrating, drawerOpen = controlDrawerOpen, editorExpanded = controlEditorExpanded)
        val control = ControlPanelView(
            this,
            compact = compact,
            cb = ControlPanelCallbacks(
                onOpenSongPicker = { openSongPicker() },
                onTogglePlay = {
                    if (!calibrating && songs.isNotEmpty()) {
                        engine.toggle()
                        if (engine.playing || engine.countdownRemainingMs > 0.0) startTicker() else stopTicker()
                        renderCurrentFrame()
                    }
                },
                onSeek = { delta ->
                    if (!calibrating) {
                        engine.seekBy(delta)
                        renderCurrentFrame()
                    }
                },
                onSeekTo = { target ->
                    if (!calibrating) {
                        engine.seekTo(target)
                        renderCurrentFrame()
                    }
                },
                onSpeed = { delta ->
                    engine.changeSpeed(delta)
                    renderCurrentFrame()
                },
                onResetSpeed = {
                    engine.setSpeed(1.0)
                    renderCurrentFrame()
                },
                onSetLoopA = {
                    engine.setLoopA()
                    renderCurrentFrame()
                },
                onSetLoopB = {
                    engine.setLoopB()
                    renderCurrentFrame()
                },
                onClearLoop = {
                    engine.clearLoop()
                    renderCurrentFrame()
                },
                onCycleDifficulty = {
                    val modes = DifficultyMode.values()
                    difficultyMode = modes[(modes.indexOf(difficultyMode) + 1) % modes.size]
                    engine.setDifficultyMode(difficultyMode)
                    scoreView?.setSong(engine.events, currentSong()?.title ?: "暂无曲目")
                    saveSettings()
                    applyStyleToViews()
                },
                onCycleVisualMode = {
                    visualMode = if (visualMode == VisualMode.APPROACH) VisualMode.WATERFALL else VisualMode.APPROACH
                    saveSettings()
                    applyStyleToViews()
                },
                onCycleInstrument = {
                    instrument = audioSynth.cycleInstrument(includeOff = true)
                    saveSettings()
                    applyStyleToViews()
                },
                onCycleTranspose = {
                    transpose = (transpose + 1) % 12
                    audioSynth.setTranspose(transpose)
                    saveSettings()
                    applyStyleToViews()
                },
                onCycleSkin = {
                    skin = if (skin == OverlaySkin.STARLIGHT) OverlaySkin.DUSK else OverlaySkin.STARLIGHT
                    saveSettings()
                    applyStyleToViews()
                },
                onCycleLabelMode = {
                    val modes = KeyLabelMode.values()
                    labelMode = modes[(modes.indexOf(labelMode) + 1) % modes.size]
                    saveSettings()
                    applyStyleToViews()
                },
                onToggleCountdown = {
                    countdownEnabled = !countdownEnabled
                    engine.countdownEnabled = countdownEnabled
                    saveSettings()
                    applyStyleToViews()
                },
                onTogglePrelight = {
                    showPrelight = !showPrelight
                    saveSettings()
                    applyStyleToViews()
                },
                onToggleCalibration = { setCalibration(!calibrating) },
                onToggleScore = { setScoreVisible(!scoreVisible) },
                onStop = { stopSelf() },
                onDrag = { dx, dy, finished -> moveControl(dx, dy, finished) },
                onPanelGeometryChanged = { locked, drawerOpen, editorExpanded ->
                    controlDrawerOpen = drawerOpen
                    controlEditorExpanded = editorExpanded
                    resizeControl(compact, locked, drawerOpen, editorExpanded)
                },
                onSizeChanged = { toggleControlSize(compact) }
            )
        )
        control.setSong(currentSong?.title ?: "暂无曲目")
        control.setScoreVisible(scoreVisible)
        control.setSettingsState(
            visualMode,
            skin,
            labelMode,
            instrument,
            transpose,
            countdownEnabled,
            difficultyMode,
            showPrelight
        )
        control.setLockedMode(!calibrating, keepDrawerOpen = controlDrawerOpen)

        val savedX = preferences.getFloat("control_x_$orientationKey", 1f)
        val savedY = preferences.getFloat("control_y_$orientationKey", 0.03f)
        val controlLayout = overlayParams(
            controlWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        ).apply {
            x = (if (savedX >= 1f) screenWidth - controlWidth - dp(14) else (savedX * screenWidth).toInt())
                .coerceIn(0, max(0, screenWidth - controlWidth))
            y = (savedY * screenHeight).toInt()
                .coerceIn(dp(8), max(dp(8), screenHeight - dp(80)))
        }

        keyView = guide
        scoreView = score
        controlView = control
        keyParams = guideParams
        scoreParams = scoreLayout
        controlParams = controlLayout

        try {
            windowManager.addView(guide, guideParams)
            if (scoreVisible) {
                windowManager.addView(score, scoreLayout)
                scoreAttached = true
            }
            windowManager.addView(control, controlLayout)
        } catch (_: Exception) {
            removeWindows()
            stopSelf()
        }
        if (managerActive) setToolsVisible(false)
    }

    private fun setCalibration(enabled: Boolean) {
        calibrating = enabled
        if (enabled) pausePlayback()
        controlView?.setLockedMode(!enabled, keepDrawerOpen = false)
        keyView?.setCalibrationMode(enabled)
        scoreView?.setEditing(enabled)
        keyParams?.let { params ->
            params.flags = keyFlags(enabled)
            try { keyView?.let { windowManager.updateViewLayout(it, params) } } catch (_: Exception) { }
        }
        scoreParams?.let { params ->
            params.flags = scoreFlags(enabled)
            if (scoreAttached) try { scoreView?.let { windowManager.updateViewLayout(it, params) } } catch (_: Exception) { }
        }
        renderCurrentFrame()
        handler.post { bringToolsToFront() }
    }

    private fun bringToolsToFront() {
        val control = controlView ?: return
        val controlLayout = controlParams ?: return
        if (scoreAttached) {
            val score = scoreView
            val scoreLayout = scoreParams
            if (score != null && scoreLayout != null) {
                try { windowManager.removeViewImmediate(score) } catch (_: Exception) { }
                try { windowManager.addView(score, scoreLayout) } catch (_: Exception) { scoreAttached = false }
            }
        }
        try {
            windowManager.removeViewImmediate(control)
            windowManager.addView(control, controlLayout)
        } catch (_: Exception) { }
    }

    private fun setScoreVisible(visible: Boolean) {
        if (scoreVisible == visible && scoreAttached == visible) return
        scoreVisible = visible
        val score = scoreView ?: return
        val params = scoreParams ?: return
        if (visible && !scoreAttached) {
            try {
                windowManager.addView(score, params)
                scoreAttached = true
                handler.post { bringToolsToFront() }
            } catch (_: Exception) { scoreAttached = false }
        } else if (!visible && scoreAttached) {
            try { windowManager.removeViewImmediate(score) } catch (_: Exception) { }
            scoreAttached = false
        }
        controlView?.setScoreVisible(scoreAttached)
        preferences.edit().putBoolean("score_visible", scoreAttached).apply()
    }

    private fun moveControl(dx: Float, dy: Float, finished: Boolean) {
        val view = controlView ?: return
        val params = controlParams ?: return
        val (screenWidth, screenHeight) = screenBounds()
        if (!finished) {
            params.x = (params.x + dx.toInt()).coerceIn(0, max(0, screenWidth - params.width))
            params.y = (params.y + dy.toInt()).coerceIn(0, max(0, screenHeight - max(view.height, dp(56))))
            try { windowManager.updateViewLayout(view, params) } catch (_: Exception) { }
        } else {
            val orientationKey = if (screenWidth >= screenHeight) "landscape" else "portrait"
            preferences.edit()
                .putFloat("control_x_$orientationKey", params.x.toFloat() / screenWidth)
                .putFloat("control_y_$orientationKey", params.y.toFloat() / screenHeight)
                .apply()
        }
    }

    private fun resizeControl(compact: Boolean, locked: Boolean, drawerOpen: Boolean, editorExpanded: Boolean) {
        val view = controlView ?: return
        val params = controlParams ?: return
        val (screenWidth, screenHeight) = screenBounds()
        val oldRight = params.x + params.width
        params.width = controlWidth(compact, locked, drawerOpen, editorExpanded).coerceAtMost(screenWidth - dp(8))
        // Keep right-anchored feel if pill sits on the right half of the screen
        if (oldRight > screenWidth / 2) {
            params.x = (oldRight - params.width).coerceIn(0, max(0, screenWidth - params.width))
        } else {
            params.x = params.x.coerceIn(0, max(0, screenWidth - params.width))
        }
        params.y = params.y.coerceIn(0, max(0, screenHeight - dp(72)))
        try { windowManager.updateViewLayout(view, params) } catch (_: Exception) { }
    }

    private fun toggleControlSize(compact: Boolean) {
        controlLarge = !controlLarge
        preferences.edit().putBoolean("control_large", controlLarge).apply()
        resizeControl(compact, !calibrating, controlDrawerOpen, controlEditorExpanded)
    }

    private fun selectSong(id: String) {
        val song = songs.firstOrNull { it.id == id } ?: return
        currentSongId = id
        pausePlayback()
        engine = createEngine(song.events)
        scoreView?.setSong(engine.events, song.title)
        controlView?.setSong(song.title)
        preferences.edit().putString("selected_song_id", id).remove("selected_song").apply()
        closeSongPicker()
        renderCurrentFrame()
    }

    private fun reloadSongs() {
        val pickerWasOpen = songPickerView != null
        closeSongPicker()
        songs = songRepository.visibleSongs()
        val current = songs.firstOrNull { it.id == currentSongId } ?: songs.firstOrNull()
        if (current?.id != currentSongId) {
            pausePlayback()
            engine = createEngine(current?.events.orEmpty())
        }
        currentSongId = current?.id
        preferences.edit().putString("selected_song_id", currentSongId).remove("selected_song").apply()
        scoreView?.setSong(engine.events, current?.title ?: "暂无曲目")
        controlView?.setSong(current?.title ?: "暂无曲目")
        renderCurrentFrame()
        if (pickerWasOpen && !managerActive) openSongPicker()
    }

    private fun setToolsVisible(visible: Boolean) {
        val state = if (visible) View.VISIBLE else View.GONE
        keyView?.visibility = state
        scoreView?.visibility = state
        controlView?.visibility = state
        songPickerView?.visibility = state
        keyParams?.let { params ->
            params.flags = if (visible) keyFlags(calibrating) else keyFlags(calibrating) or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            keyView?.let { try { windowManager.updateViewLayout(it, params) } catch (_: Exception) { } }
        }
        if (scoreAttached) scoreParams?.let { params ->
            params.flags = if (visible) scoreFlags(calibrating) else scoreFlags(calibrating) or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            scoreView?.let { try { windowManager.updateViewLayout(it, params) } catch (_: Exception) { } }
        }
        controlParams?.let { params ->
            val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            params.flags = if (visible) baseFlags else baseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            controlView?.let { try { windowManager.updateViewLayout(it, params) } catch (_: Exception) { } }
        }
    }

    private fun openSongManager(importNow: Boolean = false) {
        closeSongPicker()
        pausePlayback()
        managerActive = true
        setToolsVisible(false)
        try {
            startActivity(
                Intent(this, SongManagerActivity::class.java)
                    .putExtra(SongManagerActivity.EXTRA_FROM_OVERLAY, true)
                    .putExtra(SongManagerActivity.EXTRA_OPEN_IMPORT, importNow)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        } catch (_: Exception) {
            managerActive = false
            setToolsVisible(true)
        }
    }

    private fun openSongPicker() {
        if (songPickerView != null) {
            closeSongPicker()
            return
        }
        songs = songRepository.visibleSongs()
        val (screenWidth, screenHeight) = screenBounds()
        val width = min(dp(360), (screenWidth * 0.78f).toInt()).coerceAtLeast(dp(270))
        val height = min(dp(490), (screenHeight * 0.80f).toInt()).coerceAtLeast(dp(250))
        val picker = SongPickerView(
            this,
            songs = songs,
            selectedId = currentSongId,
            skin = skin,
            onSelect = { selectSong(it) },
            onPreview = { song, onDone -> audioSynth.previewSong(song.events, maxMs = 4000L, onFinished = onDone) },
            onStopPreview = { audioSynth.stopPreview() },
            onImport = { openSongManager(true) },
            onManage = { openSongManager() },
            onClose = { closeSongPicker() }
        )
        // Omit FLAG_NOT_FOCUSABLE while SongPickerView is open so the search EditText accepts keyboard input cleanly.
        val params = overlayParams(
            width,
            height,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        ).apply {
            x = ((screenWidth - width) / 2).coerceAtLeast(0)
            y = ((screenHeight - height) / 2).coerceAtLeast(0)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        }
        songPickerView = picker
        songPickerParams = params
        try {
            windowManager.addView(picker, params)
        } catch (_: Exception) {
            songPickerView = null
            songPickerParams = null
        }
    }

    private fun closeSongPicker() {
        audioSynth.stopPreview()
        songPickerView?.let { try { windowManager.removeViewImmediate(it) } catch (_: Exception) { } }
        songPickerView = null
        songPickerParams = null
    }

    private fun controlWidth(compact: Boolean, locked: Boolean, drawerOpen: Boolean, editorExpanded: Boolean): Int {
        val widthDp = when {
            locked && !drawerOpen -> if (controlLarge) 184 else 160
            locked && drawerOpen -> if (compact) 256 else 292
            !editorExpanded -> if (compact) 172 else 196
            compact -> if (controlLarge) 264 else 236
            else -> if (controlLarge) 320 else 286
        }
        return dp(widthDp)
    }

    private fun moveScore(dx: Float, dy: Float, finished: Boolean) {
        val view = scoreView ?: return
        val params = scoreParams ?: return
        val (screenWidth, screenHeight) = screenBounds()
        if (!finished) {
            params.x = (params.x + dx.toInt()).coerceIn(0, max(0, screenWidth - params.width))
            params.y = (params.y + dy.toInt()).coerceIn(0, max(0, screenHeight - params.height))
            try { windowManager.updateViewLayout(view, params) } catch (_: Exception) { }
        } else {
            saveScoreLayout(screenWidth, screenHeight, params)
        }
    }

    private fun resizeScore(dx: Float, dy: Float, finished: Boolean) {
        val view = scoreView ?: return
        val params = scoreParams ?: return
        val (screenWidth, screenHeight) = screenBounds()
        if (!finished) {
            params.width = (params.width + dx.toInt()).coerceIn(dp(180), max(dp(180), screenWidth - params.x))
            params.height = (params.height + dy.toInt()).coerceIn(dp(70), max(dp(70), screenHeight - params.y))
            try { windowManager.updateViewLayout(view, params) } catch (_: Exception) { }
        } else {
            saveScoreLayout(screenWidth, screenHeight, params)
        }
    }

    private fun transformKeyGrid(mode: KeyDragMode, dx: Float, dy: Float, finished: Boolean) {
        val view = keyView ?: return
        val params = keyParams ?: return
        val (screenWidth, screenHeight) = screenBounds()
        val padding = dp(KeyGuideView.HANDLE_TOUCH_PADDING_DP)
        val margin = dp(12)
        val minWidth = dp(250) + padding * 2
        val minHeight = dp(150) + padding * 2

        if (!finished) {
            val oldRight = params.x + params.width
            val oldBottom = params.y + params.height
            when (mode) {
                KeyDragMode.MOVE -> {
                    params.x = (params.x + dx.toInt()).coerceIn(
                        margin - padding,
                        screenWidth - margin - params.width + padding
                    )
                    params.y = (params.y + dy.toInt()).coerceIn(
                        margin - padding,
                        screenHeight - margin - params.height + padding
                    )
                }
                KeyDragMode.TOP_LEFT -> {
                    params.x = coerceResizeStart(params.x + dx.toInt(), margin - padding, oldRight - minWidth)
                    params.y = coerceResizeStart(params.y + dy.toInt(), margin - padding, oldBottom - minHeight)
                    params.width = oldRight - params.x
                    params.height = oldBottom - params.y
                }
                KeyDragMode.TOP_RIGHT -> {
                    params.width = coerceResizeSize(
                        params.width + dx.toInt(),
                        minWidth,
                        screenWidth - margin - params.x + padding
                    )
                    params.y = coerceResizeStart(params.y + dy.toInt(), margin - padding, oldBottom - minHeight)
                    params.height = oldBottom - params.y
                }
                KeyDragMode.BOTTOM_LEFT -> {
                    params.x = coerceResizeStart(params.x + dx.toInt(), margin - padding, oldRight - minWidth)
                    params.width = oldRight - params.x
                    params.height = coerceResizeSize(
                        params.height + dy.toInt(),
                        minHeight,
                        screenHeight - margin - params.y + padding
                    )
                }
                KeyDragMode.BOTTOM_RIGHT -> {
                    params.width = coerceResizeSize(
                        params.width + dx.toInt(),
                        minWidth,
                        screenWidth - margin - params.x + padding
                    )
                    params.height = coerceResizeSize(
                        params.height + dy.toInt(),
                        minHeight,
                        screenHeight - margin - params.y + padding
                    )
                }
                KeyDragMode.NONE -> Unit
            }
            try { windowManager.updateViewLayout(view, params) } catch (_: Exception) { }
        } else {
            saveGridLayout(screenWidth, screenHeight, params, padding)
        }
    }

    private fun coerceResizeStart(value: Int, lower: Int, upper: Int): Int =
        if (upper >= lower) value.coerceIn(lower, upper) else lower

    private fun coerceResizeSize(value: Int, minimum: Int, maximum: Int): Int {
        val safeMinimum = min(minimum, maximum)
        return value.coerceIn(safeMinimum, maximum)
    }

    private fun saveGridLayout(
        screenWidth: Int,
        screenHeight: Int,
        params: WindowManager.LayoutParams,
        padding: Int
    ) {
        val orientationKey = if (screenWidth >= screenHeight) "landscape" else "portrait"
        saveGrid(
            orientationKey,
            RectF(
                (params.x + padding).toFloat() / screenWidth,
                (params.y + padding).toFloat() / screenHeight,
                (params.x + params.width - padding).toFloat() / screenWidth,
                (params.y + params.height - padding).toFloat() / screenHeight
            )
        )
    }

    private fun saveScoreLayout(screenWidth: Int, screenHeight: Int, params: WindowManager.LayoutParams) {
        val orientationKey = if (screenWidth >= screenHeight) "landscape" else "portrait"
        preferences.edit()
            .putFloat("score_x_$orientationKey", params.x.toFloat() / screenWidth)
            .putFloat("score_y_$orientationKey", params.y.toFloat() / screenHeight)
            .putFloat("score_w_$orientationKey", params.width.toFloat() / screenWidth)
            .putFloat("score_h_$orientationKey", params.height.toFloat() / screenHeight)
            .apply()
    }

    private fun removeWindows() {
        controlView?.cleanup()
        listOf(keyView, scoreView, controlView, songPickerView).forEach { view ->
            if (view != null) try { windowManager.removeViewImmediate(view) } catch (_: Exception) { }
        }
        keyView = null
        scoreView = null
        controlView = null
        songPickerView = null
        keyParams = null
        scoreParams = null
        controlParams = null
        songPickerParams = null
        scoreAttached = false
    }

    private fun overlayParams(width: Int, height: Int, flags: Int) = WindowManager.LayoutParams(
        width,
        height,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        flags,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun keyFlags(isCalibration: Boolean): Int {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        flags = if (isCalibration) {
            flags or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        } else {
            flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        return flags
    }

    private fun scoreFlags(isEditing: Boolean): Int {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (!isEditing) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        return flags
    }

    private fun screenBounds(): Pair<Int, Int> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val bounds = windowManager.currentWindowMetrics.bounds
        bounds.width() to bounds.height()
    } else {
        @Suppress("DEPRECATION")
        resources.displayMetrics.widthPixels to resources.displayMetrics.heightPixels
    }

    private fun saveGrid(key: String, rect: RectF) {
        preferences.edit()
            .putFloat("grid_${key}_left", rect.left)
            .putFloat("grid_${key}_top", rect.top)
            .putFloat("grid_${key}_right", rect.right)
            .putFloat("grid_${key}_bottom", rect.bottom)
            .apply()
    }

    private fun loadGrid(key: String): RectF? {
        val leftKey = "grid_${key}_left"
        if (!preferences.contains(leftKey)) return null
        return RectF(
            preferences.getFloat(leftKey, 0.28f),
            preferences.getFloat("grid_${key}_top", 0.10f),
            preferences.getFloat("grid_${key}_right", 0.72f),
            preferences.getFloat("grid_${key}_bottom", 0.62f)
        )
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, OverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("云间练琴悬浮窗运行中")
            .setContentText("锁定后点击 ⚙ 可随时调速、设 AB 循环、切音色")
            .setContentIntent(openIntent)
            .addAction(Notification.Action.Builder(null, "停止", stopIntent).build())
            .setOngoing(true)
            .build()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "练琴悬浮窗", NotificationManager.IMPORTANCE_LOW)
        channel.description = "保持练琴提示显示在游戏上方"
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
