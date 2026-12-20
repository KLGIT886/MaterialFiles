/*
 * Copyright (c) 2026 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.video

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.SeekBar
import androidx.annotation.StringRes
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import java.io.IOException
import java.util.Locale
import java8.nio.file.DirectoryIteratorException
import java8.nio.file.Path
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.parcelize.Parcelize
import me.zhanghai.android.files.R
import me.zhanghai.android.files.databinding.VideoPlayerFragmentBinding
import me.zhanghai.android.files.file.FileItem
import me.zhanghai.android.files.file.MimeType
import me.zhanghai.android.files.file.fileProviderUri
import me.zhanghai.android.files.file.guessFromPath
import me.zhanghai.android.files.file.isVideo
import me.zhanghai.android.files.file.loadFileItem
import me.zhanghai.android.files.provider.archive.isArchivePath
import me.zhanghai.android.files.provider.common.newDirectoryStream
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.util.ParcelableArgs
import me.zhanghai.android.files.util.args
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.finish
import me.zhanghai.android.files.util.showToast
import me.zhanghai.android.files.util.valueCompat
import me.zhanghai.android.files.util.withChooser

class VideoPlayerFragment : Fragment() {
    private val args by args<Args>()

    private lateinit var binding: VideoPlayerFragmentBinding

    private var player: ExoPlayer? = null

    private val handler = Handler(Looper.getMainLooper())

    private var mediaUri: Uri? = null
    private var currentPath: Path? = null
    private var playlist: List<FileItem> = emptyList()
    private var playlistIndex = -1

    private var isLocked = false
    private var controlsVisible = false
    private var lockButtonVisible = false
    private var isScrubbing = false
    private var isSpeedBoosted = false
    private var hasShownChooser = false

    private var touchSlop = 0
    private var downX = 0f
    private var downY = 0f
    private var lastPanX = 0f
    private var lastPanY = 0f
    private var longPressTriggered = false
    private var multiTouchGesture = false
    private var longPressRunnable: Runnable? = null

    private var zoomScale = MIN_ZOOM
    private var zoomOffsetX = 0f
    private var zoomOffsetY = 0f
    private lateinit var scaleGestureDetector: ScaleGestureDetector

    private val hideControlsRunnable = Runnable {
        val player = player
        if (!isLocked && !isScrubbing && controlsVisible && player != null && player.isPlaying) {
            setControlsVisible(false)
        }
    }

    private val hideLockButtonWhileLockedRunnable = Runnable {
        if (isLocked) {
            setLockButtonVisible(false)
        }
    }

    private val progressUpdateRunnable = object : Runnable {
        override fun run() {
            if (!controlsVisible) {
                return
            }
            updateProgress()
            handler.postDelayed(this, PROGRESS_UPDATE_INTERVAL_MS)
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            updatePlayPauseButton()
            updateBufferingIndicator()
            when (playbackState) {
                Player.STATE_BUFFERING -> binding.errorLayout.isVisible = false
                Player.STATE_READY -> {
                    binding.errorLayout.isVisible = false
                    val player = player
                    if (player != null && player.playWhenReady) {
                        scheduleHideControls()
                    } else {
                        setControlsVisible(true)
                    }
                }
                Player.STATE_ENDED -> {
                    stopSpeedBoost()
                    setControlsVisible(true)
                    updateProgress()
                }
                Player.STATE_IDLE -> {}
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            binding.playerView.keepScreenOn = isPlaying
            updatePlayPauseButton()
            if (!isPlaying && isSpeedBoosted) {
                stopSpeedBoost()
            }
            if (isPlaying) {
                scheduleHideControls()
            } else {
                handler.removeCallbacks(hideControlsRunnable)
                val player = player
                if (player != null && player.playbackState == Player.STATE_READY &&
                    !player.playWhenReady) {
                    setControlsVisible(true)
                }
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            updatePlayPauseButton()
            if (playWhenReady) {
                scheduleHideControls()
            } else {
                handler.removeCallbacks(hideControlsRunnable)
                if (isSpeedBoosted) {
                    stopSpeedBoost()
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            handlePlayerError(error)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View =
        VideoPlayerFragmentBinding.inflate(inflater, container, false)
            .also { binding = it }
            .root

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(requireActivity().window, false)
        hideSystemBars()

        touchSlop = ViewConfiguration.get(requireContext()).scaledTouchSlop
        setupInsets()
        setupViews()

        val media = resolveMedia()
        if (media == null) {
            showToast(R.string.video_player_error_generic)
            finish()
            return
        }
        mediaUri = media.first
        currentPath = args.intent.extraPath
        updateTitle()
        loadPlaylist(currentPath)

        val renderersFactory = DefaultRenderersFactory(requireContext())
            .setEnableDecoderFallback(true)
            .setMediaCodecSelector(HardwareMediaCodecSelector)
        val exoPlayer = ExoPlayer.Builder(requireContext(), renderersFactory)
            .setAudioAttributes(
                androidx.media3.common.AudioAttributes.DEFAULT,
                /* handleAudioFocus = */ true
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        player = exoPlayer
        binding.playerView.player = exoPlayer
        exoPlayer.addListener(playerListener)
        exoPlayer.setMediaItem(createMediaItem(media.first, media.second))
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
        updatePlayPauseButton()
        updateProgress()
        setControlsVisible(true)
    }

    override fun onResume() {
        super.onResume()

        hideSystemBars()
        val player = player
        if (player != null && player.playbackState == Player.STATE_READY && !player.isPlaying) {
            setControlsVisible(true)
        }
    }

    override fun onStop() {
        super.onStop()

        if (isSpeedBoosted) {
            stopSpeedBoost()
        }
        val player = player
        if (player != null && (player.isPlaying || player.playWhenReady)) {
            player.pause()
        }
        handler.removeCallbacks(hideLockButtonWhileLockedRunnable)
        if (isLocked) {
            setLockButtonVisible(false)
        }
    }

    override fun onDestroyView() {
        cancelScheduledLongPress()
        if (isSpeedBoosted) {
            stopSpeedBoost()
        }
        handler.removeCallbacksAndMessages(null)
        binding.playerView.player = null
        player?.let {
            it.removeListener(playerListener)
            it.release()
        }
        player = null

        super.onDestroyView()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)

        resetZoom()
        updateRotateButton()
        hideSystemBars()
        binding.root.post { hideSystemBars() }
    }

    private fun setupInsets() {
        val topBarPaddingTop = binding.topBar.paddingTop
        val bottomBarPaddingBottom = binding.bottomBar.paddingBottom
        val speedIndicatorMarginTop =
            (binding.speedIndicator.layoutParams as ViewGroup.MarginLayoutParams).topMargin
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val systemBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            binding.root.updatePadding(left = systemBars.left, right = systemBars.right)
            binding.topBar.updatePadding(top = topBarPaddingTop + systemBars.top)
            binding.bottomBar.updatePadding(bottom = bottomBarPaddingBottom + systemBars.bottom)
            (binding.speedIndicator.layoutParams as ViewGroup.MarginLayoutParams).topMargin =
                speedIndicatorMarginTop + systemBars.top
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupViews() {
        scaleGestureDetector = ScaleGestureDetector(
            requireContext(),
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                    cancelScheduledLongPress()
                    longPressTriggered = false
                    if (isSpeedBoosted) {
                        stopSpeedBoost()
                    }
                    return true
                }

                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    zoomBy(detector.scaleFactor, detector.focusX, detector.focusY)
                    return true
                }
            }
        ).apply {
            isQuickScaleEnabled = false
        }
        binding.gestureView.setOnClickListener {
            if (!isLocked) {
                setControlsVisible(!controlsVisible)
            }
        }
        binding.gestureView.setOnTouchListener { view, event ->
            if (isLocked) {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    revealLockButtonWhileLocked()
                }
                return@setOnTouchListener true
            }
            scaleGestureDetector.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    lastPanX = event.x
                    lastPanY = event.y
                    longPressTriggered = false
                    multiTouchGesture = false
                    scheduleLongPress()
                    true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    multiTouchGesture = true
                    cancelScheduledLongPress()
                    longPressTriggered = false
                    if (isSpeedBoosted) {
                        stopSpeedBoost()
                    }
                    true
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    val remainingPointerIndex = if (event.actionIndex == 0) 1 else 0
                    if (remainingPointerIndex < event.pointerCount) {
                        lastPanX = event.getX(remainingPointerIndex)
                        lastPanY = event.getY(remainingPointerIndex)
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (event.pointerCount > 1 || scaleGestureDetector.isInProgress) {
                        cancelScheduledLongPress()
                        return@setOnTouchListener true
                    }
                    if (zoomScale > MIN_ZOOM) {
                        val dx = event.x - lastPanX
                        val dy = event.y - lastPanY
                        lastPanX = event.x
                        lastPanY = event.y
                        if (abs(event.x - downX) > touchSlop ||
                            abs(event.y - downY) > touchSlop) {
                            cancelScheduledLongPress()
                        }
                        panZoomBy(dx, dy)
                    } else if (!longPressTriggered &&
                        (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop)) {
                        cancelScheduledLongPress()
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    cancelScheduledLongPress()
                    if (longPressTriggered) {
                        longPressTriggered = false
                        stopSpeedBoost()
                    } else if (!multiTouchGesture &&
                        abs(event.x - downX) <= touchSlop &&
                        abs(event.y - downY) <= touchSlop) {
                        view.performClick()
                    }
                    multiTouchGesture = false
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    cancelScheduledLongPress()
                    if (longPressTriggered) {
                        longPressTriggered = false
                        stopSpeedBoost()
                    }
                    multiTouchGesture = false
                    true
                }
                else -> true
            }
        }

        binding.backButton.setOnClickListener { requireActivity().finish() }
        binding.previousButton.setOnClickListener { playPrevious() }
        binding.playPauseButton.setOnClickListener { togglePlayPause() }
        binding.nextButton.setOnClickListener { playNext() }
        binding.lockButton.setOnClickListener {
            setLocked(!isLocked)
        }
        binding.rotateButton.setOnClickListener { toggleOrientation() }
        binding.retryButton.setOnClickListener { retry() }
        binding.chooseAppButton.setOnClickListener { showChooser() }

        binding.progressSeekBar.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) {
                        return
                    }
                    val duration = player?.duration?.takeIf { it != C.TIME_UNSET && it > 0 }
                        ?: return
                    val position = duration * progress / SEEK_BAR_MAX
                    binding.timeText.text = getString(
                        R.string.video_player_time_format, formatTime(position),
                        formatTime(duration)
                    )
                }

                override fun onStartTrackingTouch(seekBar: SeekBar) {
                    isScrubbing = true
                    handler.removeCallbacks(hideControlsRunnable)
                    handler.removeCallbacks(progressUpdateRunnable)
                }

                override fun onStopTrackingTouch(seekBar: SeekBar) {
                    isScrubbing = false
                    val player = player
                    val duration = player?.duration?.takeIf { it != C.TIME_UNSET && it > 0 }
                    if (player != null && duration != null) {
                        player.seekTo(duration * seekBar.progress / SEEK_BAR_MAX)
                    }
                    if (controlsVisible) {
                        startProgressUpdates()
                        scheduleHideControls()
                    }
                }
            }
        )

        updateRotateButton()
        updateLockButton()
        updatePlaylistButtons()
    }

    private fun loadPlaylist(path: Path?) {
        if (path == null || path.isArchivePath) {
            playlist = emptyList()
            playlistIndex = -1
            updatePlaylistButtons()
            return
        }
        val showHiddenFiles = Settings.FILE_LIST_SHOW_HIDDEN_FILES.valueCompat
        viewLifecycleOwner.lifecycleScope.launch {
            val playlist = withContext(Dispatchers.IO) {
                loadVideoPlaylist(path, showHiddenFiles)
            }
            if (!isAdded) {
                return@launch
            }
            this@VideoPlayerFragment.playlist = playlist
            this@VideoPlayerFragment.playlistIndex = playlist.indexOfFirst { it.path == path }
            if (this@VideoPlayerFragment.playlistIndex == -1) {
                this@VideoPlayerFragment.playlist = emptyList()
            }
            updatePlaylistButtons()
        }
    }

    private fun loadVideoPlaylist(path: Path, showHiddenFiles: Boolean): List<FileItem> {
        val fileList = mutableListOf<FileItem>()
        try {
            path.parent?.newDirectoryStream()?.use { directoryStream ->
                for (child in directoryStream) {
                    try {
                        val file = child.loadFileItem()
                        if (!file.attributes.isDirectory && !file.path.isArchivePath &&
                            file.mimeType.isVideo &&
                            (showHiddenFiles || !file.isHidden || child == path)) {
                            fileList.add(file)
                        }
                    } catch (e: DirectoryIteratorException) {
                        e.printStackTrace()
                    } catch (e: IOException) {
                        e.printStackTrace()
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        if (fileList.none { it.path == path }) {
            try {
                fileList.add(path.loadFileItem())
            } catch (e: IOException) {
                e.printStackTrace()
            }
        }
        fileList.sortWith(
            compareBy<FileItem> { it.nameCollationKey }.thenBy { it.path.toString() }
        )
        return fileList
    }

    private fun updatePlaylistButtons() {
        val hasPrevious = playlistIndex > 0
        val hasNext = playlistIndex >= 0 && playlistIndex < playlist.lastIndex
        binding.previousButton.isInvisible = !hasPrevious
        binding.previousButton.isEnabled = hasPrevious
        binding.nextButton.isInvisible = !hasNext
        binding.nextButton.isEnabled = hasNext
    }

    private fun playPrevious() {
        if (playlistIndex > 0) {
            playPlaylistItem(playlistIndex - 1)
        }
    }

    private fun playNext() {
        if (playlistIndex in 0 until playlist.lastIndex) {
            playPlaylistItem(playlistIndex + 1)
        }
    }

    private fun playPlaylistItem(index: Int) {
        val item = playlist.getOrNull(index) ?: return
        if (index == playlistIndex) {
            return
        }
        playlistIndex = index
        cancelScheduledLongPress()
        longPressTriggered = false
        multiTouchGesture = false
        resetZoom()
        if (isSpeedBoosted) {
            stopSpeedBoost()
        }
        handler.removeCallbacks(hideControlsRunnable)
        isScrubbing = false
        hasShownChooser = false
        binding.errorLayout.isVisible = false
        binding.bufferingIndicator.isVisible = true
        val uri = item.path.fileProviderUri
        mediaUri = uri
        currentPath = item.path
        updateTitle()
        val player = player
        if (player != null) {
            player.setMediaItem(createMediaItem(uri, item.mimeType.value))
            player.prepare()
            player.playWhenReady = true
        }
        updatePlaylistButtons()
        updatePlayPauseButton()
        updateProgress()
        setControlsVisible(true)
        scheduleHideControls()
    }

    private fun resolveMedia(): Pair<Uri, String?>? {
        val intent = args.intent
        val path = intent.extraPath
        val intentUri = intent.data
        val uri = when {
            intentUri == null -> path?.fileProviderUri
            intentUri.scheme == "file" && path != null -> path.fileProviderUri
            else -> intentUri
        } ?: return null
        val mimeType = intent.type?.takeIf { it.isNotEmpty() && it != "*/*" }
            ?: path?.let { MimeType.guessFromPath(it.toString()).value }
            ?: try {
                requireContext().contentResolver.getType(uri)
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
        return uri to mimeType
    }

    private fun updateTitle() {
        val uri = mediaUri ?: return
        val title = currentPath?.fileName?.toString() ?: resolveDisplayName(uri)
            ?: getString(R.string.video_player_title)
        requireActivity().title = title
        binding.titleText.text = title
    }

    private fun resolveDisplayName(uri: Uri): String? {
        if (uri.scheme == "content") {
            try {
                requireContext().contentResolver.query(
                    uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index != -1) {
                            cursor.getString(index)?.let { return it }
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        return uri.lastPathSegment
    }

    private fun createMediaItem(uri: Uri, mimeType: String?): MediaItem =
        MediaItem.Builder()
            .setUri(uri)
            .apply {
                if (mimeType != null && mimeType.startsWith("video/") && mimeType != "video/*") {
                    setMimeType(mimeType)
                }
            }
            .build()

    private fun updateRotateButton() {
        val isLandscape =
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        binding.rotateButton.contentDescription = getString(
            if (isLandscape) {
                R.string.video_player_rotate_to_portrait
            } else {
                R.string.video_player_rotate_to_landscape
            }
        )
    }

    private fun toggleOrientation() {
        val isLandscape =
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        requireActivity().requestedOrientation = if (isLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        hideSystemBars()
    }

    private fun zoomBy(scaleFactor: Float, focusX: Float, focusY: Float) {
        val oldScale = zoomScale
        val newScale = (oldScale * scaleFactor).coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (newScale == oldScale) {
            return
        }
        val centerX = binding.playerView.width / 2f
        val centerY = binding.playerView.height / 2f
        val scaleDelta = newScale / oldScale
        zoomOffsetX =
            focusX - centerX - (focusX - centerX - zoomOffsetX) * scaleDelta
        zoomOffsetY =
            focusY - centerY - (focusY - centerY - zoomOffsetY) * scaleDelta
        zoomScale = newScale
        applyZoomTransform()
    }

    private fun panZoomBy(dx: Float, dy: Float) {
        zoomOffsetX += dx
        zoomOffsetY += dy
        applyZoomTransform()
    }

    private fun applyZoomTransform() {
        val playerView = binding.playerView
        val maxOffsetX = playerView.width * (zoomScale - MIN_ZOOM) / 2f
        val maxOffsetY = playerView.height * (zoomScale - MIN_ZOOM) / 2f
        zoomOffsetX = zoomOffsetX.coerceIn(-maxOffsetX, maxOffsetX)
        zoomOffsetY = zoomOffsetY.coerceIn(-maxOffsetY, maxOffsetY)
        playerView.scaleX = zoomScale
        playerView.scaleY = zoomScale
        playerView.translationX = zoomOffsetX
        playerView.translationY = zoomOffsetY
    }

    private fun resetZoom() {
        zoomScale = MIN_ZOOM
        zoomOffsetX = 0f
        zoomOffsetY = 0f
        if (::binding.isInitialized) {
            applyZoomTransform()
        }
    }

    private fun hideSystemBars() {
        val window = requireActivity().window
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun updateLockButton() {
        binding.lockButton.setImageResource(
            if (isLocked) R.drawable.lock_icon_white_24dp else R.drawable.lock_open_icon_white_24dp
        )
        binding.lockButton.contentDescription = getString(
            if (isLocked) R.string.video_player_unlock else R.string.video_player_lock
        )
    }

    private fun setLockButtonVisible(visible: Boolean) {
        if (lockButtonVisible == visible) {
            return
        }
        lockButtonVisible = visible
        val lockButton = binding.lockButton
        lockButton.animate().cancel()
        if (visible) {
            lockButton.alpha = 0f
            lockButton.isVisible = true
            lockButton.animate()
                .alpha(1f)
                .setDuration(CONTROLS_ANIMATION_MS)
                .start()
        } else {
            lockButton.animate()
                .alpha(0f)
                .setDuration(CONTROLS_ANIMATION_MS)
                .withEndAction {
                    if (!lockButtonVisible) {
                        lockButton.isVisible = false
                    }
                }
                .start()
        }
    }

    private fun revealLockButtonWhileLocked() {
        setLockButtonVisible(true)
        handler.removeCallbacks(hideLockButtonWhileLockedRunnable)
        handler.postDelayed(hideLockButtonWhileLockedRunnable, CONTROLS_HIDE_TIMEOUT_MS)
    }

    private fun setLocked(locked: Boolean) {
        if (isLocked == locked) {
            return
        }
        isLocked = locked
        if (locked) {
            cancelScheduledLongPress()
            longPressTriggered = false
            if (isSpeedBoosted) {
                stopSpeedBoost()
            }
            handler.removeCallbacks(hideLockButtonWhileLockedRunnable)
            setControlsVisible(false)
            setLockButtonVisible(false)
        } else {
            handler.removeCallbacks(hideLockButtonWhileLockedRunnable)
            setControlsVisible(true)
        }
        updateLockButton()
    }

    private fun updatePlayPauseButton() {
        val player = player
        val (iconRes, contentDescriptionRes) = when {
            player == null -> R.drawable.play_arrow_icon_white_24dp to R.string.video_player_play
            player.playbackState == Player.STATE_ENDED ->
                R.drawable.replay_icon_white_24dp to R.string.video_player_replay
            player.playWhenReady ->
                R.drawable.pause_icon_white_24dp to R.string.video_player_pause
            else -> R.drawable.play_arrow_icon_white_24dp to R.string.video_player_play
        }
        binding.playPauseButton.setImageResource(iconRes)
        binding.playPauseButton.contentDescription = getString(contentDescriptionRes)
    }

    private fun togglePlayPause() {
        val player = player ?: return
        when {
            player.playbackState == Player.STATE_ENDED -> {
                player.seekTo(0)
                player.play()
            }
            player.isPlaying || player.playWhenReady -> player.pause()
            player.playbackState == Player.STATE_IDLE -> {
                player.prepare()
                player.play()
            }
            else -> player.play()
        }
        updatePlayPauseButton()
        setControlsVisible(true)
        scheduleHideControls()
    }

    private fun setControlsVisible(visible: Boolean) {
        val target = visible && !isLocked
        if (controlsVisible == target) {
            return
        }
        controlsVisible = target
        val controlsLayout = binding.controlsLayout
        controlsLayout.animate().cancel()
        setLockButtonVisible(target)
        if (target) {
            controlsLayout.alpha = 0f
            controlsLayout.isVisible = true
            controlsLayout.animate()
                .alpha(1f)
                .setDuration(CONTROLS_ANIMATION_MS)
                .start()
            startProgressUpdates()
            scheduleHideControls()
        } else {
            controlsLayout.animate()
                .alpha(0f)
                .setDuration(CONTROLS_ANIMATION_MS)
                .withEndAction {
                    if (!controlsVisible) {
                        controlsLayout.isVisible = false
                    }
                }
                .start()
            stopProgressUpdates()
            handler.removeCallbacks(hideControlsRunnable)
        }
    }

    private fun scheduleHideControls() {
        handler.removeCallbacks(hideControlsRunnable)
        val player = player
        if (!isLocked && !isScrubbing && controlsVisible && player != null && player.isPlaying) {
            handler.postDelayed(hideControlsRunnable, CONTROLS_HIDE_TIMEOUT_MS)
        }
    }

    private fun updateBufferingIndicator() {
        val player = player
        binding.bufferingIndicator.isVisible =
            player != null && player.playbackState == Player.STATE_BUFFERING &&
                !binding.errorLayout.isVisible
    }

    private fun startProgressUpdates() {
        handler.removeCallbacks(progressUpdateRunnable)
        updateProgress()
        handler.postDelayed(progressUpdateRunnable, PROGRESS_UPDATE_INTERVAL_MS)
    }

    private fun stopProgressUpdates() {
        handler.removeCallbacks(progressUpdateRunnable)
    }

    private fun updateProgress() {
        val player = player ?: return
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        if (!isScrubbing) {
            val position = player.currentPosition.coerceAtLeast(0)
            binding.progressSeekBar.progress = positionToProgress(position, duration)
            binding.timeText.text = getString(
                R.string.video_player_time_format, formatTime(position),
                if (duration > 0) formatTime(duration) else "--:--"
            )
        }
        binding.progressSeekBar.secondaryProgress =
            positionToProgress(player.bufferedPosition.coerceAtLeast(0), duration)
    }

    private fun positionToProgress(position: Long, duration: Long): Int =
        if (duration > 0) {
            (position * SEEK_BAR_MAX / duration).toInt().coerceIn(0, SEEK_BAR_MAX)
        } else {
            0
        }

    private fun formatTime(timeMillis: Long): String {
        val totalSeconds = timeMillis.coerceAtLeast(0) / 1000
        val seconds = totalSeconds % 60
        val minutes = (totalSeconds / 60) % 60
        val hours = totalSeconds / 3600
        return if (hours > 0) {
            String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
        }
    }

    private fun scheduleLongPress() {
        cancelScheduledLongPress()
        val runnable = Runnable {
            longPressRunnable = null
            val player = player ?: return@Runnable
            if (isLocked || !player.isPlaying) {
                return@Runnable
            }
            longPressTriggered = true
            startSpeedBoost()
        }
        longPressRunnable = runnable
        handler.postDelayed(runnable, ViewConfiguration.getLongPressTimeout().toLong())
    }

    private fun cancelScheduledLongPress() {
        longPressRunnable?.let { handler.removeCallbacks(it) }
        longPressRunnable = null
    }

    private fun startSpeedBoost() {
        if (isLocked || isSpeedBoosted) {
            return
        }
        val player = player ?: return
        if (!player.isPlaying) {
            return
        }
        isSpeedBoosted = true
        player.setPlaybackSpeed(SPEED_BOOST)
        binding.speedIndicator.isVisible = true
        handler.removeCallbacks(hideControlsRunnable)
        binding.gestureView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    private fun stopSpeedBoost() {
        if (!isSpeedBoosted) {
            return
        }
        isSpeedBoosted = false
        player?.setPlaybackSpeed(NORMAL_PLAYBACK_SPEED)
        binding.speedIndicator.isVisible = false
        scheduleHideControls()
    }

    private fun handlePlayerError(error: PlaybackException) {
        error.printStackTrace()
        if (isSpeedBoosted) {
            stopSpeedBoost()
        }
        val formatError = isUnsupportedFormatError(error)
        if (isLocked) {
            setLocked(false)
        }
        showErrorView(
            if (formatError) {
                R.string.video_player_unsupported_format
            } else {
                R.string.video_player_error_generic
            },
            formatError
        )
        if (formatError && !hasShownChooser) {
            hasShownChooser = true
            showChooser()
        }
    }

    private fun isUnsupportedFormatError(error: PlaybackException): Boolean =
        when (error.errorCode) {
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED -> true
            else -> false
        }

    private fun showErrorView(@StringRes messageRes: Int, isFormatError: Boolean) {
        binding.errorText.setText(messageRes)
        binding.retryButton.isVisible = !isFormatError
        binding.chooseAppButton.isVisible = mediaUri != null
        binding.errorLayout.isVisible = true
        binding.bufferingIndicator.isVisible = false
        setControlsVisible(false)
    }

    private fun retry() {
        val player = player ?: return
        binding.errorLayout.isVisible = false
        binding.bufferingIndicator.isVisible = true
        player.prepare()
        player.play()
        updatePlayPauseButton()
        setControlsVisible(true)
    }

    private fun showChooser() {
        val uri = mediaUri ?: return
        val context = requireContext()
        val viewIntent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "video/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        viewIntent.clipData = ClipData.newRawUri("", uri)
        val title = getString(R.string.video_player_choose_app_title)
        val chooser = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val excludeComponents = try {
                context.packageManager.queryIntentActivities(
                    viewIntent, PackageManager.MATCH_DEFAULT_ONLY
                ).map { it.activityInfo }
                    .filter { it.packageName == context.packageName }
                    .map { ComponentName(it.packageName, it.name) }
                    .toMutableList()
            } catch (e: Exception) {
                e.printStackTrace()
                mutableListOf()
            }
            val playerComponent = ComponentName(context, VideoPlayerActivity::class.java)
            if (playerComponent !in excludeComponents) {
                excludeComponents += playerComponent
            }
            viewIntent.withChooser(title).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, excludeComponents.toTypedArray())
            }
        } else {
            val handlers = try {
                context.packageManager.queryIntentActivities(
                    viewIntent, PackageManager.MATCH_DEFAULT_ONLY
                ).map { it.activityInfo }.filter { it.packageName != context.packageName }
            } catch (e: Exception) {
                e.printStackTrace()
                emptyList()
            }
            if (handlers.isEmpty()) {
                showToast(R.string.activity_not_found)
                return
            }
            val firstIntent = Intent(viewIntent)
                .setClassName(handlers.first().packageName, handlers.first().name)
            val otherIntents = handlers.drop(1)
                .map { Intent(viewIntent).setClassName(it.packageName, it.name) }
                .toTypedArray()
            Intent.createChooser(firstIntent, title).apply {
                putExtra(Intent.EXTRA_INITIAL_INTENTS, otherIntents)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        try {
            startActivity(chooser)
        } catch (e: ActivityNotFoundException) {
            showToast(R.string.activity_not_found)
        }
    }

    @Parcelize
    class Args(val intent: Intent) : ParcelableArgs

    private object HardwareMediaCodecSelector : MediaCodecSelector {
        override fun getDecoderInfos(
            mimeType: String,
            requiresSecureDecoder: Boolean,
            requiresTunnelingDecoder: Boolean
        ): List<MediaCodecInfo> =
            MediaCodecUtil.getDecoderInfos(
                mimeType, requiresSecureDecoder, requiresTunnelingDecoder
            ).sortedByDescending { it.hardwareAccelerated }
    }

    companion object {
        private const val CONTROLS_HIDE_TIMEOUT_MS = 3500L
        private const val CONTROLS_ANIMATION_MS = 150L
        private const val PROGRESS_UPDATE_INTERVAL_MS = 250L
        private const val SEEK_BAR_MAX = 1000
        private const val NORMAL_PLAYBACK_SPEED = 1f
        private const val SPEED_BOOST = 2f
        private const val MIN_ZOOM = 1f
        private const val MAX_ZOOM = 4f
    }
}
