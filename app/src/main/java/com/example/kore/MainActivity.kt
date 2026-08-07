package com.example.kore

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.datasource.DefaultDataSource
import com.example.kore.ui.theme.KoreTheme
import kotlinx.coroutines.*
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.nio.ByteBuffer

@OptIn(ExperimentalMaterial3Api::class, UnstableApi::class)
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent {
            KoreTheme {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = Color(0xFF1E1A2A),
                    contentColor = Color.White
                ) { innerPadding ->
                    KaraokeScreen(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    )
                }
            }
        }
    }
}

@UnstableApi
@Composable
fun KaraokeScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    // Preferences setup
    val prefs = remember { context.getSharedPreferences("kore_prefs", Context.MODE_PRIVATE) }
    val defaultSong = remember {
        try {
            context.assets.list("test_streams")
                ?.mapNotNull { fileName ->
                    when {
                        fileName.endsWith("_v.mp4") -> fileName.substringBefore("_v.mp4")
                        fileName.endsWith("_v.mp3") -> fileName.substringBefore("_v.mp3")
                        fileName.endsWith("_i.mp3") -> fileName.substringBefore("_i.mp3")
                        fileName.endsWith("_a.mp3") -> fileName.substringBefore("_a.mp3")
                        fileName.endsWith("_m.mid") -> fileName.substringBefore("_m.mid")
                        else -> null
                    }
                }
                ?.firstOrNull() ?: "那声再见从未走远"
        } catch (e: Exception) {
            "那声再见从未走远"
        }
    }
    val userName = remember { mutableStateOf(prefs.getString("user_name", "张大爷") ?: "张大爷") }
    val videoUriStr = remember { mutableStateOf(prefs.getString("video_uri", "asset:///test_streams/${defaultSong}_v.mp4") ?: "asset:///test_streams/${defaultSong}_v.mp4") }
    val vocalAudioUriStr = remember { mutableStateOf(prefs.getString("vocal_audio_uri", "asset:///test_streams/${defaultSong}_v.mp3") ?: "asset:///test_streams/${defaultSong}_v.mp3") }
    val backingAudioUriStr = remember { mutableStateOf(prefs.getString("backing_audio_uri", "asset:///test_streams/${defaultSong}_i.mp3") ?: "asset:///test_streams/${defaultSong}_i.mp3") }
    val practiceAudioUriStr = remember { mutableStateOf(prefs.getString("practice_audio_uri", "asset:///test_streams/${defaultSong}_a.mp3") ?: "asset:///test_streams/${defaultSong}_a.mp3") }

    val videoUri = remember {
        mutableStateOf(if (videoUriStr.value.isNotEmpty()) Uri.parse(videoUriStr.value) else null)
    }
    val vocalAudioUri = remember {
        mutableStateOf(if (vocalAudioUriStr.value.isNotEmpty()) Uri.parse(vocalAudioUriStr.value) else null)
    }
    val backingAudioUri = remember {
        mutableStateOf(if (backingAudioUriStr.value.isNotEmpty()) Uri.parse(backingAudioUriStr.value) else null)
    }
    val practiceAudioUri = remember {
        mutableStateOf(if (practiceAudioUriStr.value.isNotEmpty()) Uri.parse(practiceAudioUriStr.value) else null)
    }

    // Main Interactive States
    val songTitle = remember { mutableStateOf(prefs.getString("song_title", defaultSong) ?: defaultSong) }
    val audioTrackMode = remember { mutableStateOf("vocal") } // "vocal" (人声示范), "backing" (伴奏示范), "practice" (练习示范)
    val addedAudioSources = remember { mutableStateListOf<String>() }
    val isRecording = remember { mutableStateOf(false) }
    val isRecordingPaused = remember { mutableStateOf(false) }
    val isProcessingAudio = remember { mutableStateOf(false) }
    val showPlayerControls = remember { mutableStateOf(true) } // Controls visible or hidden
    val currentAmplitude = remember { mutableFloatStateOf(0f) }

    // Song files existence states
    val hasVideoFile = remember { mutableStateOf(false) }
    val hasVocalFile = remember { mutableStateOf(false) }
    val hasBackingFile = remember { mutableStateOf(false) }
    val hasPracticeFile = remember { mutableStateOf(false) }
    val hasMidiFile = remember { mutableStateOf(false) }

    // Dynamic scanning of song files on change
    LaunchedEffect(songTitle.value) {
        val assetsList = try {
            context.assets.list("test_streams") ?: emptyArray()
        } catch (e: Exception) {
            emptyArray()
        }
        val song = songTitle.value
        hasVideoFile.value = assetsList.contains("${song}_v.mp4")
        hasVocalFile.value = assetsList.contains("${song}_v.mp3")
        hasBackingFile.value = assetsList.contains("${song}_i.mp3")
        hasPracticeFile.value = assetsList.contains("${song}_a.mp3")
        hasMidiFile.value = assetsList.contains("${song}_m.mid")

        val savedSongNoLongerExists = !hasVideoFile.value &&
            !hasVocalFile.value &&
            !hasBackingFile.value &&
            !hasPracticeFile.value &&
            !hasMidiFile.value
        if (savedSongNoLongerExists && song != defaultSong) {
            songTitle.value = defaultSong
            videoUri.value = Uri.parse("asset:///test_streams/${defaultSong}_v.mp4")
            vocalAudioUri.value = Uri.parse("asset:///test_streams/${defaultSong}_v.mp3")
            backingAudioUri.value = Uri.parse("asset:///test_streams/${defaultSong}_i.mp3")
            practiceAudioUri.value = Uri.parse("asset:///test_streams/${defaultSong}_a.mp3")
            prefs.edit()
                .putString("song_title", defaultSong)
                .putString("video_uri", videoUri.value.toString())
                .putString("vocal_audio_uri", vocalAudioUri.value.toString())
                .putString("backing_audio_uri", backingAudioUri.value.toString())
                .putString("practice_audio_uri", practiceAudioUri.value.toString())
                .apply()
        }
    }

    // Audio track selection safety drift
    LaunchedEffect(hasVocalFile.value, hasBackingFile.value, hasPracticeFile.value) {
        val currentMode = audioTrackMode.value
        if (currentMode == "vocal" && !hasVocalFile.value) {
            if (hasBackingFile.value) {
                audioTrackMode.value = "backing"
            } else if (hasPracticeFile.value) {
                audioTrackMode.value = "practice"
            }
        } else if (currentMode == "backing" && !hasBackingFile.value) {
            if (hasVocalFile.value) {
                audioTrackMode.value = "vocal"
            } else if (hasPracticeFile.value) {
                audioTrackMode.value = "practice"
            }
        } else if (currentMode == "practice" && !hasPracticeFile.value) {
            if (hasBackingFile.value) {
                audioTrackMode.value = "backing"
            } else if (hasVocalFile.value) {
                audioTrackMode.value = "vocal"
            }
        }
    }

    // Dialog Toggle States
    val showSongSelectorDialog = remember { mutableStateOf(false) }
    val showShareDialog = remember { mutableStateOf(false) }
    val showReRecordConfirmDialog = remember { mutableStateOf(false) }
    val showFinishConfirmDialog = remember { mutableStateOf(false) }
    val hasFinishedCurrentSession = remember { mutableStateOf(false) }
    val showCalibrationDialog = remember { mutableStateOf(false) }
    val isCalibrating = remember { mutableStateOf(false) }
    val calibrationResult = remember { mutableStateOf<Int?>(null) }
    val calibrationError = remember { mutableStateOf<String?>(null) }
    val showSettingsDialog = remember { mutableStateOf(false) }
    val showWorksManager = remember { mutableStateOf(false) }
    val debugPitchMode = remember { mutableStateOf(prefs.getBoolean("debug_pitch_mode", false)) }

    // ExoPlayer States
    val isPlaying = remember { mutableStateOf(false) }
    val playbackState = remember { mutableIntStateOf(Player.STATE_IDLE) }
    val currentPosition = remember { mutableLongStateOf(0L) }
    val duration = remember { mutableLongStateOf(0L) }

    // Saved audio file descriptors
    val lastSavedFilePath = remember { mutableStateOf("") }
    val lastSavedFileName = remember { mutableStateOf("") }

    // MIDI & Real-time Scoring States
    val liveScore = remember { mutableIntStateOf(0) }
    val maxScore = remember { mutableIntStateOf(0) }
    var lastMidiTimeline by remember { mutableStateOf<List<com.example.kore.midi.StandardMidiNote>?>(null) }
    val liveRating = remember { mutableStateOf<com.example.kore.midi.ScoreState?>(null) }
    val userPitchMidi = remember { mutableIntStateOf(0) }
    val expectedPitchMidi = remember { mutableIntStateOf(0) }
    val pitchDeviation = remember { mutableFloatStateOf(0f) }
    val userPitchFloat = remember { mutableFloatStateOf(0f) }
    var scoreEngine: com.example.kore.midi.MidiScoreEngine? by remember { mutableStateOf(null) }

    // Cache file descriptor
    val activeTempFile = remember { File(context.cacheDir, "temp_mic_recording.raw") }

    // Init ExoPlayer
    val exoPlayer = remember {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_OFF
        }
    }

    // Mic permission check state
    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    // Permission Launcher
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasMicPermission = isGranted
        if (!isGranted) {
            Toast.makeText(context, "需要麦克风权限才能录制您唱歌的干声", Toast.LENGTH_LONG).show()
        }
    }



    // Listen to video progress transitions & STATE_ENDED auto-stop
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying.value = playing
                if (isRecording.value) {
                    isRecordingPaused.value = !playing
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                playbackState.intValue = state
                if (state == Player.STATE_READY) {
                    duration.longValue = exoPlayer.duration.coerceAtLeast(0L)
                } else if (state == Player.STATE_ENDED) {
                    // Situation B: Auto-stop and save when playback reaches end
                    if (isRecording.value && !isProcessingAudio.value) {
                        isProcessingAudio.value = true
                        isRecording.value = false
                        isRecordingPaused.value = false
                        showPlayerControls.value = true
                        exoPlayer.pause()
                        
                        // Calculate hardware latency silently
                        val calculatedLatency = estimateAudioLatency(context)
                        
                        stopRecordingAndSave(
                            context = context,
                            tempFile = activeTempFile,
                            song = songTitle.value,
                            user = userName.value,
                            latency = calculatedLatency,
                            currentAmplitude = currentAmplitude,
                            onSaveComplete = { file, name ->
                                lastSavedFilePath.value = file.absolutePath
                                lastSavedFileName.value = name
                                isProcessingAudio.value = false
                                showShareDialog.value = true
                            },
                            onSaveError = {
                                isProcessingAudio.value = false
                            }
                        )
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                Toast.makeText(context, "视频播放出错: ${error.localizedMessage}", Toast.LENGTH_SHORT).show()
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
                if (isRecording.value && !isRecordingPaused.value) {
                    exoPlayer.pause()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Slide progress bar update loop
    LaunchedEffect(isPlaying.value) {
        if (isPlaying.value) {
            while (isPlaying.value) {
                currentPosition.longValue = exoPlayer.currentPosition
                delay(150)
            }
        }
    }

    // Media file loading and merging source setup
    LaunchedEffect(videoUri.value, vocalAudioUri.value, backingAudioUri.value, practiceAudioUri.value,
                   hasVideoFile.value, hasVocalFile.value, hasBackingFile.value, hasPracticeFile.value) {
        val currentPos = exoPlayer.currentPosition
        val wasPlaying = exoPlayer.isPlaying

        val vUri = if (hasVideoFile.value) videoUri.value else null
        val vocUri = if (hasVocalFile.value) vocalAudioUri.value else null
        val bgUri = if (hasBackingFile.value) backingAudioUri.value else null
        val pracUri = if (hasPracticeFile.value) practiceAudioUri.value else null

        if (vUri != null) {
            val dataSourceFactory = DefaultDataSource.Factory(context)
            val mediaSourceFactory = ProgressiveMediaSource.Factory(dataSourceFactory)
            
            val videoSource = mediaSourceFactory.createMediaSource(MediaItem.fromUri(vUri))
            
            val sources = mutableListOf<androidx.media3.exoplayer.source.MediaSource>(videoSource)
            addedAudioSources.clear()
            
            if (vocUri != null) {
                val vocalSource = mediaSourceFactory.createMediaSource(
                    MediaItem.Builder()
                        .setUri(vocUri)
                        .setMediaId("vocal")
                        .build()
                )
                sources.add(vocalSource)
                addedAudioSources.add("vocal")
            }
            if (bgUri != null) {
                val backingSource = mediaSourceFactory.createMediaSource(
                    MediaItem.Builder()
                        .setUri(bgUri)
                        .setMediaId("backing")
                        .build()
                )
                sources.add(backingSource)
                addedAudioSources.add("backing")
            }
            if (pracUri != null) {
                val practiceSource = mediaSourceFactory.createMediaSource(
                    MediaItem.Builder()
                        .setUri(pracUri)
                        .setMediaId("practice")
                        .build()
                )
                sources.add(practiceSource)
                addedAudioSources.add("practice")
            }

            val mediaSource = if (sources.size > 1) {
                MergingMediaSource(*sources.toTypedArray())
            } else {
                videoSource
            }

            exoPlayer.setMediaSource(mediaSource)
            exoPlayer.prepare()
            if (currentPos > 0L) {
                exoPlayer.seekTo(currentPos)
            }
            if (wasPlaying || isRecording.value) {
                exoPlayer.play()
            } else {
                exoPlayer.pause()
            }
        } else {
            exoPlayer.clearMediaItems()
            addedAudioSources.clear()
        }
    }

    // Seamless track selection for Vocal, Backing or Practice
    LaunchedEffect(audioTrackMode.value, addedAudioSources.toList(), exoPlayer.currentTracks) {
        val tracks = exoPlayer.currentTracks
        val audioGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        
        if (audioGroups.isEmpty()) return@LaunchedEffect
        
        // Determine if video source has an audio track
        val videoHasAudio = audioGroups.size > addedAudioSources.size
        
        val targetMode = audioTrackMode.value
        val targetIndexInAdded = addedAudioSources.indexOf(targetMode)
        
        if (targetIndexInAdded != -1) {
            val targetGroupIndex = if (videoHasAudio) targetIndexInAdded + 1 else targetIndexInAdded
            if (targetGroupIndex in audioGroups.indices) {
                val targetGroup = audioGroups[targetGroupIndex]
                val override = TrackSelectionOverride(targetGroup.mediaTrackGroup, 0)
                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                    .buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                    .addOverride(override)
                    .build()
            }
        }
    }



    // Start Recording helper
    fun startRecordingFlow() {
        if (!hasMicPermission) {
            permissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
            return
        }

        isRecording.value = true
        isRecordingPaused.value = false
        showPlayerControls.value = false
        hasFinishedCurrentSession.value = false

        // Force player to 0 and begin playback
        exoPlayer.seekTo(0)
        exoPlayer.play()

        // Initialize score engine and reset scoring states
        val systemLatencyMs = if (AudioCalibrator.getCalibratedLatency(context) > 0) {
            AudioCalibrator.getCalibratedLatency(context)
        } else {
            estimateAudioLatency(context)
        }
        val midiTimeline = loadMidiTimeline(context, songTitle.value)
        val engineInstance = com.example.kore.midi.MidiScoreEngine(midiTimeline, systemLatencyMs)
        scoreEngine = engineInstance

        // Calculate maxScore only if midiTimeline changes (to avoid redundant calculations)
        if (midiTimeline != lastMidiTimeline) {
            lastMidiTimeline = midiTimeline
            maxScore.intValue = engineInstance.calculateMaxPerfectScore()
        }

        liveScore.intValue = 0
        liveRating.value = null
        userPitchMidi.intValue = 0
        expectedPitchMidi.intValue = 0
        pitchDeviation.floatValue = 0f
        userPitchFloat.floatValue = 0f

        // Kick off AudioRecord standard recorder
        startAudioRecording(
            context = context,
            tempFile = activeTempFile,
            isRecordingState = isRecording,
            isRecordingPausedState = isRecordingPaused,
            currentAmplitude = currentAmplitude,
            getCurrentPosition = { exoPlayer.currentPosition },
            scoreEngine = engineInstance,
            onScoreUpdated = { result, userPitchFloatVal ->
                liveRating.value = result.scoreState
                userPitchMidi.intValue = result.currentPitch
                expectedPitchMidi.intValue = result.expectedPitch
                pitchDeviation.floatValue = result.pitchDeviation
                userPitchFloat.floatValue = userPitchFloatVal
                
                // Increment total score
                if (result.scoreDelta > 0) {
                    liveScore.intValue += result.scoreDelta
                }
            }
        )
    }

    // Stop Recording helper
    fun stopRecordingFlow() {
        if (!isRecording.value || isProcessingAudio.value) return
        isProcessingAudio.value = true
        isRecording.value = false
        isRecordingPaused.value = false
        showPlayerControls.value = true
        exoPlayer.pause()

        // Estimate current output device latency compensation quietly
        val calculatedLatency = estimateAudioLatency(context)

        stopRecordingAndSave(
            context = context,
            tempFile = activeTempFile,
            song = songTitle.value,
            user = userName.value,
            latency = calculatedLatency,
            currentAmplitude = currentAmplitude,
            onSaveComplete = { file, name ->
                lastSavedFilePath.value = file.absolutePath
                lastSavedFileName.value = name
                isProcessingAudio.value = false
                showShareDialog.value = true
                hasFinishedCurrentSession.value = true
            },
            onSaveError = {
                isProcessingAudio.value = false
            }
        )
    }

    // Re-record flow: resets everything and starts a fresh session
    fun reRecordFlow() {
        // Discard current active session
        try {
            activeAudioRecord?.stop()
            activeAudioRecord?.release()
            activeAudioRecord = null
        } catch (e: Exception) {
            e.printStackTrace()
        }
        try {
            activeAec?.release()
            activeAec = null
            activeNs?.release()
            activeNs = null
        } catch (e: Exception) {
            e.printStackTrace()
        }
        activeRecordJob?.cancel()
        activeRecordJob = null
        
        currentAmplitude.value = 0f
        isRecordingPaused.value = false

        if (activeTempFile.exists()) {
            activeTempFile.delete()
        }

        Toast.makeText(context, "已重置并开始重新录音", Toast.LENGTH_SHORT).show()
        
        // Restart recording
        startRecordingFlow()
    }

    // Breathing effect calculations
    val infiniteTransition = rememberInfiniteTransition(label = "mic_pulse")
    val breathingAlpha by infiniteTransition.animateFloat(
        initialValue = 0.3f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(850, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "alpha"
    )

    if (showWorksManager.value) {
        WorksManagementScreen(
            context = context,
            modifier = modifier,
            onBack = { showWorksManager.value = false }
        )
    } else if (showSettingsDialog.value) {
        SettingsScreen(
            context = context,
            prefs = prefs,
            showCalibrationDialog = showCalibrationDialog,
            isCalibrating = isCalibrating,
            calibrationResult = calibrationResult,
            calibrationError = calibrationError,
            coroutineScope = coroutineScope,
            debugPitchMode = debugPitchMode,
            modifier = modifier,
            onBack = { showSettingsDialog.value = false }
        )
    } else {
        // Full Screen Container with WeSing Starry Dark gradient background
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(
                    brush = androidx.compose.ui.graphics.Brush.verticalGradient(
                        colors = listOf(Color(0xFF1E1A2A), Color(0xFF110E1B))
                    )
                )
        ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            // 0. Top Header Bar containing Back button, Song Title and More options
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = { (context as? ComponentActivity)?.onBackPressedDispatcher?.onBackPressed() },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ArrowBack,
                        contentDescription = "返回",
                        tint = Color.White
                    )
                }

                Text(
                    text = songTitle.value.ifEmpty { "未选择歌曲" },
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )

                var showMoreMenu by remember { mutableStateOf(false) }
                Box {
                    IconButton(
                        onClick = { showMoreMenu = true },
                        enabled = !isProcessingAudio.value,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "更多",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    DropdownMenu(
                        expanded = showMoreMenu,
                        onDismissRequest = { showMoreMenu = false },
                        modifier = Modifier.background(Color(0xFF1E1E24))
                    ) {
                        DropdownMenuItem(
                            text = { Text("作品管理", color = Color.White) },
                            onClick = {
                                showMoreMenu = false
                                showWorksManager.value = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("设置", color = Color.White) },
                            onClick = {
                                showMoreMenu = false
                                showSettingsDialog.value = true
                            }
                        )
                    }
                }
            }

            // Real-time Score Progress capsule
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Score Progress capsule
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .background(Color.White.copy(alpha = 0.1f), shape = RoundedCornerShape(17.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.15f), shape = RoundedCornerShape(17.dp))
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Avatar box
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .background(Color(0xFFE0E0E0), shape = CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = null,
                            tint = Color(0xFF616161),
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    // Score
                    Text(
                        text = "${liveScore.intValue}",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Black
                    )

                    // Progress bar
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(4.dp)
                            .background(Color.White.copy(alpha = 0.2f), shape = RoundedCornerShape(2.dp))
                    ) {
                        val ratio = (liveScore.intValue.toFloat() / maxScore.intValue.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(ratio)
                                .background(Color(0xFFFFB300), shape = RoundedCornerShape(2.dp))
                        )
                    }

                    // Level/grade target
                    val currentPercentage = (liveScore.intValue.toFloat() / maxScore.intValue.coerceAtLeast(1).toFloat() * 100f)
                    val nextGrade = when {
                        currentPercentage >= 95f -> "SSS"
                        currentPercentage >= 90f -> "SS"
                        currentPercentage >= 80f -> "S"
                        currentPercentage >= 70f -> "A"
                        currentPercentage >= 60f -> "B"
                        else -> "C"
                    }
                    Text(
                        text = nextGrade,
                        color = Color(0xFFFFCC00),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(end = 8.dp)
                    )
                }
            }

            // All-in-one Scrolling MIDI Pitch Canvas (occupying the space above the video)
            if (isRecording.value && hasMidiFile.value) {
                val systemLatencyMs = if (AudioCalibrator.getCalibratedLatency(context) > 0) {
                    AudioCalibrator.getCalibratedLatency(context)
                } else {
                    estimateAudioLatency(context)
                }
                val midiTimeline = remember(songTitle.value) { loadMidiTimeline(context, songTitle.value) }
                ScrollingPitchTimeline(
                    currentPositionMs = currentPosition.longValue,
                    latencyMs = systemLatencyMs,
                    midiTimeline = midiTimeline,
                    userPitch = if (userPitchFloat.floatValue > 0f && !isRecordingPaused.value) userPitchFloat.floatValue else -1f,
                    pitchDeviation = pitchDeviation.floatValue,
                    liveScore = liveScore.intValue,
                    maxScore = maxScore.intValue,
                    liveRating = liveRating.value,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .background(Color(0xFF0F0F12))
                )
            }

            // 1. Core Video / Sheet music scroll area (fills remaining top height)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clickable(enabled = !isProcessingAudio.value) {
                        // Clicking anywhere on the video area toggles Play/Pause naturally
                        val targetUri = videoUri.value
                        if (targetUri != null) {
                            if (isPlaying.value) {
                                exoPlayer.pause()
                            } else {
                                // If the progress has reached the end, automatically seek back to 0
                                if (playbackState.intValue == Player.STATE_ENDED) {
                                    exoPlayer.seekTo(0)
                                }
                                exoPlayer.play()
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                val activeUri = videoUri.value
                if (activeUri != null && hasVideoFile.value) {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                useController = false
                                resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                                player = exoPlayer
                            }
                        },
                        update = { playerView ->
                            playerView.player = exoPlayer
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    // Empty placeholder layout
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = Color(0x66FFFFFF),
                            modifier = Modifier.size(56.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            "未导入简谱视频",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "请点击下方的 [选歌] 按钮来导入本地视频与音频",
                            color = Color.Gray,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                // 2. Bottom-Aligned Control Bar (Play/Pause + SeekBar) (Hidden during recording)
                if (showPlayerControls.value) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .background(Color(0x7F000000))
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Play/Pause Button on the bottom-left corner!
                        IconButton(
                            onClick = {
                                val targetUri = videoUri.value
                                if (targetUri != null) {
                                    if (isPlaying.value) {
                                        exoPlayer.pause()
                                    } else {
                                        if (playbackState.intValue == Player.STATE_ENDED) {
                                            exoPlayer.seekTo(0)
                                        }
                                        exoPlayer.play()
                                    }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = if (isPlaying.value) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (isPlaying.value) "暂停" else "播放",
                                tint = Color.White,
                                modifier = Modifier.size(28.dp)
                            )
                        }

                        // Keep the seek bar rendering stable across OEM themes and display densities.
                        PlaybackSeekBar(
                            value = currentPosition.longValue.toFloat(),
                            onValueChange = { newValue ->
                                currentPosition.longValue = newValue.toLong()
                                exoPlayer.seekTo(newValue.toLong())
                            },
                            valueRange = 0f..duration.longValue.toFloat().coerceAtLeast(1f),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Real-time pitch debug panel. Keep it visible while the mode is enabled so
                // users can verify the MIDI timeline before starting a recording.
                if (debugPitchMode.value && hasMidiFile.value) {
                    val debugMidiTimeline = remember(songTitle.value) {
                        loadMidiTimeline(context, songTitle.value)
                    }
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color.Black.copy(alpha = 0.75f)),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF6200EE)),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 8.dp)
                            .width(280.dp),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                "实时音高调试面板",
                                color = Color(0xFFFFCC00),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center
                            )
                            HorizontalDivider(color = Color.White.copy(alpha = 0.15f))
                            
                            // Expected Pitch row
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("期待音高 (Expected):", color = Color.Gray, fontSize = 11.sp)
                                val expMidi = if (expectedPitchMidi.intValue > 0) {
                                    expectedPitchMidi.intValue
                                } else {
                                    debugMidiTimeline.find {
                                        currentPosition.longValue in it.startTimeMs..it.endTimeMs
                                    }?.pitch ?: 0
                                }
                                val expHz = if (expMidi > 0) {
                                    val hz = 440.0 * Math.pow(2.0, (expMidi - 69.0) / 12.0)
                                    String.format(java.util.Locale.US, "%.1f Hz", hz)
                                } else "0.0 Hz"
                                Text(
                                    text = if (expMidi > 0) "${midiToNoteName(expMidi)} (MIDI $expMidi) | $expHz" else "无音符",
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            
                            // User Pitch row
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("用户发声 (User):", color = Color.Gray, fontSize = 11.sp)
                                val usrPitch = userPitchFloat.floatValue
                                val usrMidi = userPitchMidi.intValue
                                val usrHz = if (usrPitch > 0f) {
                                    val hz = 440.0 * Math.pow(2.0, (usrPitch - 69.0) / 12.0)
                                    String.format(java.util.Locale.US, "%.1f Hz", hz)
                                } else "0.0 Hz"
                                Text(
                                    text = if (usrPitch > 0f) "${midiToNoteName(usrMidi)} (MIDI ${String.format(java.util.Locale.US, "%.1f", usrPitch)}) | $usrHz" else "未发声",
                                    color = if (usrPitch > 0f) Color(0xFF34C759) else Color.LightGray,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            
                            // Deviation row
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("音高偏差 (Deviation):", color = Color.Gray, fontSize = 11.sp)
                                val dev = pitchDeviation.floatValue
                                val devText = if (userPitchFloat.floatValue > 0f) {
                                    val cents = Math.round(dev * 100)
                                    if (cents > 0) "+$cents 音分 (半音: +${String.format(java.util.Locale.US, "%.2f", dev)})"
                                    else "$cents 音分 (半音: ${String.format(java.util.Locale.US, "%.2f", dev)})"
                                } else "N/A"
                                val devColor = if (userPitchFloat.floatValue > 0f) {
                                    if (Math.abs(dev) <= 0.3f) Color(0xFFFF9500)
                                    else if (Math.abs(dev) <= 1.0f) Color(0xFF34C759)
                                    else Color(0xFFFF3B30)
                                } else Color.LightGray
                                Text(
                                    text = devText,
                                    color = devColor,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                } else if (debugPitchMode.value) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color.Black.copy(alpha = 0.82f)),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFF9500)),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 8.dp, start = 16.dp, end = 16.dp)
                            .fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "音符校准模式不可用",
                                color = Color(0xFFFFCC00),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "当前歌曲缺少 ${songTitle.value}_m.mid",
                                color = Color.White.copy(alpha = 0.8f),
                                fontSize = 11.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                // 1.5. Flashing Recording Status indicator overlay
                if (isRecording.value) {
                    val blinkAlpha by rememberInfiniteTransition(label = "rec_blink").animateFloat(
                        initialValue = 0.2f,
                        targetValue = 1.0f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(600, easing = LinearEasing),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "blink"
                    )

                    Row(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(12.dp)
                            .background(
                                color = Color.Black.copy(alpha = 0.6f),
                                shape = RoundedCornerShape(12.dp)
                            )
                            .border(
                                width = 1.dp,
                                color = Color(0xFFFF3C55).copy(alpha = 0.3f),
                                shape = RoundedCornerShape(12.dp)
                            )
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        // Flashing red dot / gray if paused
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .alpha(if (isRecordingPaused.value) 0.5f else blinkAlpha)
                                .background(
                                    color = if (isRecordingPaused.value) Color.Gray else Color(0xFFFF2D55),
                                    shape = CircleShape
                                )
                        )
                        // Flashing text "正在录音"
                        Text(
                            text = if (isRecordingPaused.value) "录音已暂停" else "正在录音",
                            color = if (isRecordingPaused.value) Color.Gray else Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // 3. WeSing Classic Transparent Console (height 140dp)
            val centerScale = if (isRecording.value && !isRecordingPaused.value) {
                1f + currentAmplitude.floatValue * 0.3f
            } else {
                1f
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF120E1C)) // Unified dark background to integrate the bottom UI components into a single layer
                    .padding(top = 10.dp, bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Horizontal Row of Five buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Button 1: 原唱 (DropdownMenu for vocal/backing/practice guide track)
                    var showAudioSourceMenu by remember { mutableStateOf(false) }
                    val currentSourceLabel = when (audioTrackMode.value) {
                        "vocal" -> "人声示范"
                        "backing" -> "伴奏示范"
                        "practice" -> "练习示范"
                        else -> "原唱"
                    }
                    val selectedSourceColor = Color(0xFFFFCC00)
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isProcessingAudio.value) {
                                    showAudioSourceMenu = true
                                }
                                .padding(vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = currentSourceLabel,
                                tint = selectedSourceColor,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = currentSourceLabel,
                                color = selectedSourceColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }

                        DropdownMenu(
                            expanded = showAudioSourceMenu,
                            onDismissRequest = { showAudioSourceMenu = false },
                            modifier = Modifier.background(Color(0xFF1E1E24))
                        ) {
                            if (hasVocalFile.value) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            "人声示范",
                                            color = if (audioTrackMode.value == "vocal") selectedSourceColor else Color.White,
                                            fontSize = 14.sp
                                        )
                                    },
                                    onClick = {
                                        audioTrackMode.value = "vocal"
                                        showAudioSourceMenu = false
                                    }
                                )
                            }
                            if (hasBackingFile.value) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            "伴奏示范",
                                            color = if (audioTrackMode.value == "backing") selectedSourceColor else Color.White,
                                            fontSize = 14.sp
                                        )
                                    },
                                    onClick = {
                                        audioTrackMode.value = "backing"
                                        showAudioSourceMenu = false
                                    }
                                )
                            }
                            if (hasPracticeFile.value) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            "练习示范",
                                            color = if (audioTrackMode.value == "practice") selectedSourceColor else Color.White,
                                            fontSize = 14.sp
                                        )
                                    },
                                    onClick = {
                                        audioTrackMode.value = "practice"
                                        showAudioSourceMenu = false
                                    }
                                )
                            }
                        }
                    }

                    // Button 2: 选歌 (Select Song)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .weight(1f)
                            .clickable(enabled = !isProcessingAudio.value) {
                                showSongSelectorDialog.value = true
                            }
                            .padding(vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = "选歌",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "选歌",
                            color = Color.White.copy(alpha = 0.8f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    }

                    // Button 3 (Center): Large Double-Ring Recording/Pause control
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .weight(1.5f)
                            .padding(horizontal = 4.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(72.dp)
                                .scale(centerScale)
                                .clickable(enabled = !isProcessingAudio.value) {
                                    if (isRecording.value) {
                                        if (isRecordingPaused.value) {
                                            isRecordingPaused.value = false
                                            exoPlayer.play()
                                        } else {
                                            isRecordingPaused.value = true
                                            exoPlayer.pause()
                                        }
                                    } else {
                                        startRecordingFlow()
                                    }
                                }
                        ) {
                            // Outer thin ring
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .border(1.5.dp, Color.White.copy(alpha = 0.4f), CircleShape)
                            )
                            // Inner solid red/coral circle
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(56.dp)
                                    .background(Color(0xFFFF3C55), CircleShape)
                            ) {
                                Icon(
                                    imageVector = if (isRecording.value && !isRecordingPaused.value) Icons.Default.Pause else Icons.Default.Mic,
                                    contentDescription = "播放暂停",
                                    tint = Color.White,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        val micLabel = if (isRecording.value) {
                            if (isRecordingPaused.value) "继续录音" else "暂停"
                        } else {
                            "开始录音"
                        }
                        Text(
                            text = micLabel,
                            color = Color(0xFFFF3C55),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    // Button 4: 重录 (Reset current session)
                    val canReRecord = isRecording.value
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .weight(1f)
                            .clickable(enabled = canReRecord && !isProcessingAudio.value) {
                                showReRecordConfirmDialog.value = true
                            }
                            .padding(vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "重录",
                            tint = if (canReRecord) Color.White else Color.White.copy(alpha = 0.3f),
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "重录",
                            color = if (canReRecord) Color.White.copy(alpha = 0.8f) else Color.White.copy(alpha = 0.3f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    }

                    // Button 5: 完成 (Save and popup dialog)
                    // If we have already finished the current session once, we disable it to prevent repeat clicks.
                    val canFinish = (isRecording.value || lastSavedFilePath.value.isNotEmpty()) && !hasFinishedCurrentSession.value
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .weight(1f)
                            .clickable(enabled = canFinish && !isProcessingAudio.value) {
                                if (isRecording.value) {
                                    // Check if progress is not finished yet
                                    if (currentPosition.longValue < duration.longValue - 2000L) {
                                        // Pause recording and show confirmation dialog
                                        isRecordingPaused.value = true
                                        exoPlayer.pause()
                                        showFinishConfirmDialog.value = true
                                    } else {
                                        stopRecordingFlow()
                                    }
                                } else {
                                    showShareDialog.value = true
                                }
                            }
                            .padding(vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "完成",
                            tint = if (canFinish) Color.White else Color.White.copy(alpha = 0.3f),
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "完成",
                            color = if (canFinish) Color.White.copy(alpha = 0.8f) else Color.White.copy(alpha = 0.3f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }

                // Styled Integrated Time progress capsule at the bottom
                Row(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .background(Color.White.copy(alpha = 0.08f), shape = RoundedCornerShape(12.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.1f), shape = RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = formatTime(currentPosition.longValue),
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = "/",
                        color = Color.White.copy(alpha = 0.4f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp),
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = formatTime(duration.longValue),
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        // Floating overlays removed to prevent overlaps and use structured Top Header Bar instead.


    }
    }

    if (showReRecordConfirmDialog.value) {
        Dialog(onDismissRequest = { showReRecordConfirmDialog.value = false }) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xFF1C130E), // Warm dark brown/black matching WeSing dialog style
                modifier = Modifier
                    .width(280.dp)
                    .padding(8.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFF3C55).copy(alpha = 0.25f)),
                shadowElevation = 12.dp
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Message Prompt
                    Text(
                        text = "您确定放弃当前录音重新开始吗？",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 24.dp)
                    )

                    HorizontalDivider(color = Color.White.copy(alpha = 0.12f))

                    // Buttons Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Cancel Button
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clickable { showReRecordConfirmDialog.value = false },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "取消",
                                color = Color.White.copy(alpha = 0.7f),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        // Vertical Divider line
                        Box(
                            modifier = Modifier
                                .width(0.8.dp)
                                .height(44.dp)
                                .background(Color.White.copy(alpha = 0.12f))
                        )

                        // Confirm Button
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clickable {
                                    showReRecordConfirmDialog.value = false
                                    reRecordFlow()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "确定",
                                color = Color(0xFFFF3C55), // WeSing Red Accent
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }

    if (showFinishConfirmDialog.value) {
        Dialog(onDismissRequest = {
            showFinishConfirmDialog.value = false
            isRecordingPaused.value = false
            exoPlayer.play()
        }) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xFF1C130E), // Warm dark brown/black matching WeSing dialog style
                modifier = Modifier
                    .width(280.dp)
                    .padding(8.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFF3C55).copy(alpha = 0.25f)),
                shadowElevation = 12.dp
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Message Prompt
                    Text(
                        text = "作品还没有唱完，确认完成吗？",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 24.dp)
                    )

                    HorizontalDivider(color = Color.White.copy(alpha = 0.12f))

                    // Buttons Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Cancel Button
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clickable {
                                    showFinishConfirmDialog.value = false
                                    isRecordingPaused.value = false
                                    exoPlayer.play()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "取消",
                                color = Color.White.copy(alpha = 0.7f),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        // Vertical Divider line
                        Box(
                            modifier = Modifier
                                .width(0.8.dp)
                                .height(44.dp)
                                .background(Color.White.copy(alpha = 0.12f))
                        )

                        // Confirm Button
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clickable {
                                    showFinishConfirmDialog.value = false
                                    stopRecordingFlow()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "确定",
                                color = Color(0xFFFF3C55), // WeSing Red Accent
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }

    // A. "选歌" Dialog (Pop-up Settings configuration)
    if (showSongSelectorDialog.value) {
        Dialog(onDismissRequest = { showSongSelectorDialog.value = false }) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                shadowElevation = 8.dp
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        "选歌与资料设置",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    // Singer input
                    OutlinedTextField(
                        value = userName.value,
                        onValueChange = {
                            userName.value = it
                            prefs.edit().putString("user_name", it).apply()
                        },
                        label = { Text("学员姓名 (文件命名前缀)") },
                        leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // Built-in test songs list only
                    val builtInSongs = remember {
                        try {
                            context.assets.list("test_streams")
                                ?.mapNotNull { fileName ->
                                    when {
                                        fileName.endsWith("_v.mp4") -> fileName.substringBefore("_v.mp4")
                                        fileName.endsWith("_v.mp3") -> fileName.substringBefore("_v.mp3")
                                        fileName.endsWith("_i.mp3") -> fileName.substringBefore("_i.mp3")
                                        fileName.endsWith("_a.mp3") -> fileName.substringBefore("_a.mp3")
                                        fileName.endsWith("_m.mid") -> fileName.substringBefore("_m.mid")
                                        else -> null
                                    }
                                }
                                ?.distinct()
                                ?.sorted()
                                ?: emptyList()
                        } catch (e: Exception) {
                            emptyList()
                        }
                    }

                    if (builtInSongs.isNotEmpty()) {
                        Text(
                            "选择内置测试歌曲：",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 180.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            builtInSongs.forEach { song ->
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            songTitle.value = song
                                            videoUri.value = Uri.parse("asset:///test_streams/${song}_v.mp4")
                                            vocalAudioUri.value = Uri.parse("asset:///test_streams/${song}_v.mp3")
                                            backingAudioUri.value = Uri.parse("asset:///test_streams/${song}_i.mp3")
                                            practiceAudioUri.value = Uri.parse("asset:///test_streams/${song}_a.mp3")
                                            
                                            prefs.edit().apply {
                                                 putString("song_title", song)
                                                 putString("video_uri", videoUri.value.toString())
                                                 putString("vocal_audio_uri", vocalAudioUri.value.toString())
                                                 putString("backing_audio_uri", backingAudioUri.value.toString())
                                                 putString("practice_audio_uri", practiceAudioUri.value.toString())
                                            }.apply()
                                            
                                            Toast.makeText(context, "已载入内置歌曲: $song", Toast.LENGTH_SHORT).show()
                                            showSongSelectorDialog.value = false
                                        },
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                                    )
                                ) {
                                    Text(
                                        text = song,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    } else {
                        Text(
                            "未检测到内置测试歌曲。请将对应音视频文件放入 assets/test_streams/ 目录下",
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
                        )
                    }



                    TextButton(
                        onClick = { showSongSelectorDialog.value = false },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("确定并返回", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }



    // C. 正在校准的进度与结果弹窗
    if (showCalibrationDialog.value) {
        Dialog(onDismissRequest = { 
            if (!isCalibrating.value) showCalibrationDialog.value = false 
        }) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                shadowElevation = 8.dp
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = "设备延迟校准",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    val activeRouteLabel = AudioCalibrator.getActiveRouteLabel(context)
                    Text(
                        text = "当前输出设备: $activeRouteLabel",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (isCalibrating.value) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(48.dp)
                        )
                        Text(
                            text = "正在测量延迟，系统将播放一声短促的“哔”声...\n请确保媒体音量已开启，并保持环境安静。\n(如使用耳机，请将耳机发声孔贴近手机麦克风)",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.outline,
                            textAlign = TextAlign.Center,
                            lineHeight = 18.sp
                        )
                    } else {
                        val res = calibrationResult.value
                        val err = calibrationError.value
                        if (res != null) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = Color(0xFF4CAF50),
                                modifier = Modifier.size(48.dp)
                            )
                            Text(
                                text = "校准成功！",
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF2E7D32),
                                fontSize = 16.sp
                            )
                            Text(
                                text = "测得您的 ${activeRouteLabel} 往返延迟为:\n$res 毫秒\n系统已为您自动应用并精准对齐录音。",
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        } else if (err != null) {
                            Icon(
                                imageVector = Icons.Default.Error,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(48.dp)
                            )
                            Text(
                                text = "校准未成功",
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.error,
                                fontSize = 16.sp
                            )
                            Text(
                                text = err,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                lineHeight = 18.sp
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (err != null) {
                                OutlinedButton(
                                    onClick = {
                                        isCalibrating.value = true
                                        calibrationError.value = null
                                        calibrationResult.value = null
                                        coroutineScope.launch {
                                            try {
                                                val delay = AudioCalibrator.calibrate(context)
                                                calibrationResult.value = delay
                                            } catch (e: Exception) {
                                                calibrationError.value = e.message ?: "未知错误"
                                            } finally {
                                                isCalibrating.value = false
                                            }
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("重试")
                                }
                            }
                            Button(
                                onClick = { showCalibrationDialog.value = false },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("完成")
                            }
                        }
                    }
                }
            }
        }
    }

    // B. Recording Finished Confirmation dialog (Shows preview, local path, and explicit share button)
    if (showShareDialog.value) {
        Dialog(onDismissRequest = { showShareDialog.value = false }) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color(0xFF1C130E), // Warm dark brown background
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp),
                border = androidx.compose.foundation.BorderStroke(1.5.dp, Color(0xFFFF9500).copy(alpha = 0.25f)),
                shadowElevation = 16.dp
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    val actual = liveScore.intValue
                    val maxVal = maxScore.intValue.coerceAtLeast(1)
                    val percentage = (actual.toFloat() / maxVal.toFloat() * 100f).coerceIn(0f, 100f)

                    val (grade, gradeColor) = when {
                        percentage >= 95f -> Pair("SSS", Color(0xFFFF9500)) // Golden orange
                        percentage >= 90f -> Pair("SS", Color(0xFFFFCC00))  // Yellow gold
                        percentage >= 80f -> Pair("S", Color(0xFFFF2D55))   // Coral/pinkish red
                        percentage >= 70f -> Pair("A", Color(0xFFFFB300))   // A is golden in WeSing
                        percentage >= 60f -> Pair("B", Color(0xFF007AFF))   // Blue
                        else -> Pair("C", Color(0xFF8E8E93))                // Gray
                    }

                    // 1. Grade Title & Score Row
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        // Grade text slanted (Italic) just like the screenshot
                        Text(
                            text = grade,
                            color = Color(0xFFFFCC00),
                            fontSize = 72.sp,
                            fontWeight = FontWeight.Black,
                            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
                        )

                        Column(
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "🎵 ${songTitle.value}",
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("获得总分", color = Color(0xFFD7CCC8), fontSize = 11.sp)
                                    Text("$actual", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black)
                                }
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("歌唱精准度", color = Color(0xFFD7CCC8), fontSize = 11.sp)
                                    Text("${String.format(java.util.Locale.US, "%.1f", percentage)}%", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black)
                                }
                            }
                        }
                    }

                    // 2. Banner
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFFFFECB3), shape = RoundedCornerShape(16.dp))
                            .padding(vertical = 6.dp, horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "公开发布将登上 全民好声音·单曲榜 全球 TOP1",
                            color = Color(0xFFE65100),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                    }

                    // 3. Pentagon Radar Chart
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF2A1C12), shape = RoundedCornerShape(16.dp))
                            .padding(top = 12.dp, bottom = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        // 照顾用户感受的鼓励性多维评分算法 (Encouraging multi-dimensional evaluation to protect user motivation)
                        val pitchScore = (percentage * 0.8f + 20f).coerceIn(60f, 100f).toInt()
                        val rhythmScore = (percentage * 0.7f + 30f).coerceIn(65f, 100f).toInt()
                        val skillScore = (percentage * 0.6f + 40f).coerceIn(70f, 100f).toInt()
                        val breathScore = (percentage * 0.5f + 48f).coerceIn(72f, 100f).toInt()
                        val emotionScore = (percentage * 0.5f + 50f).coerceIn(75f, 100f).toInt()

                        Box(
                            modifier = Modifier.size(240.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            RadarChart(
                                pitch = pitchScore,
                                rhythm = rhythmScore,
                                skill = skillScore,
                                breath = breathScore,
                                emotion = emotionScore,
                                overallScore = percentage,
                                modifier = Modifier.size(160.dp)
                            )

                            // Overall rating overlay
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .background(Color(0xFF1A1009).copy(alpha = 0.85f), shape = RoundedCornerShape(10.dp))
                                    .border(width = 1.dp, color = Color(0xFFFF9500).copy(alpha = 0.5f), shape = RoundedCornerShape(10.dp))
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = String.format(java.util.Locale.US, "%.2f", percentage),
                                    color = Color(0xFFFFCC00),
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Black
                                )
                            }

                            // 5 Dimension Labels
                            // Top: 音准
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.align(Alignment.TopCenter)
                            ) {
                                Text("音准", color = Color(0xFFD7CCC8), fontSize = 10.sp)
                                Text("$pitchScore", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }

                            // Top-Right: 节奏
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = 4.dp)
                            ) {
                                Text("节奏", color = Color(0xFFD7CCC8), fontSize = 10.sp)
                                Text("$rhythmScore", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }

                            // Bottom-Right: 技巧
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = 20.dp, end = 8.dp)
                            ) {
                                Text("技巧", color = Color(0xFFD7CCC8), fontSize = 10.sp)
                                Text("$skillScore", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }

                            // Bottom-Left: 气息
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.align(Alignment.BottomStart).padding(bottom = 20.dp, start = 8.dp)
                            ) {
                                Text("气息", color = Color(0xFFD7CCC8), fontSize = 10.sp)
                                Text("$breathScore", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }

                            // Top-Left: 情感
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.align(Alignment.TopStart).padding(top = 40.dp, start = 4.dp)
                            ) {
                                Text("情感", color = Color(0xFFD7CCC8), fontSize = 10.sp)
                                Text("$emotionScore", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }


                    var isPreviewPlaying by remember { mutableStateOf(false) }
                    val previewPlayer = remember { mutableStateOf<MediaPlayer?>(null) }
                    val previewPosition = remember { mutableLongStateOf(0L) }
                    val previewDuration = remember { mutableLongStateOf(0L) }
                    var isPreviewDragging by remember { mutableStateOf(false) }
                    var previewDragValue by remember { mutableFloatStateOf(0f) }

                    LaunchedEffect(isPreviewPlaying) {
                        if (isPreviewPlaying) {
                            while (isPreviewPlaying) {
                                previewPlayer.value?.let { mp ->
                                    try {
                                        if (mp.isPlaying) {
                                            previewPosition.longValue = mp.currentPosition.toLong()
                                            previewDuration.longValue = mp.duration.toLong()
                                        }
                                    } catch (e: Exception) {
                                        e.printStackTrace()
                                    }
                                }
                                delay(200)
                            }
                        }
                    }

                    if (previewDuration.longValue > 0) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Slider(
                                value = if (isPreviewDragging) previewDragValue else previewPosition.longValue.toFloat(),
                                onValueChange = { newValue ->
                                    isPreviewDragging = true
                                    previewDragValue = newValue
                                },
                                onValueChangeFinished = {
                                    isPreviewDragging = false
                                    previewPlayer.value?.seekTo(previewDragValue.toInt())
                                    previewPosition.longValue = previewDragValue.toLong()
                                },
                                valueRange = 0f..previewDuration.longValue.toFloat().coerceAtLeast(1f),
                                colors = SliderDefaults.colors(
                                    thumbColor = MaterialTheme.colorScheme.primary,
                                    activeTrackColor = MaterialTheme.colorScheme.primary,
                                    inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                            val displayPos = if (isPreviewDragging) previewDragValue.toLong() else previewPosition.longValue
                            Text(
                                text = "${formatTime(displayPos)} / ${formatTime(previewDuration.longValue)}",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                val mp = previewPlayer.value
                                if (mp != null) {
                                    if (isPreviewPlaying) {
                                        mp.pause()
                                        isPreviewPlaying = false
                                    } else {
                                        mp.start()
                                        isPreviewPlaying = true
                                    }
                                } else {
                                    try {
                                        val newPlayer = MediaPlayer().apply {
                                            setDataSource(lastSavedFilePath.value)
                                            prepare()
                                            start()
                                            setOnCompletionListener {
                                                isPreviewPlaying = false
                                                previewPosition.longValue = 0L
                                            }
                                        }
                                        previewPlayer.value = newPlayer
                                        previewDuration.longValue = newPlayer.duration.toLong()
                                        isPreviewPlaying = true
                                    } catch (e: Exception) {
                                        Toast.makeText(context, "无法播放录音: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp),
                            shape = RoundedCornerShape(21.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.3f)),
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.Transparent,
                                contentColor = Color.White
                            )
                        ) {
                            Icon(
                                imageVector = if (isPreviewPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = if (isPreviewPlaying) "暂停试听" else "播放试听",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }

                        Button(
                            onClick = {
                                // Release player first
                                previewPlayer.value?.release()
                                previewPlayer.value = null
                                isPreviewPlaying = false

                                // Share file via FileProvider
                                val file = File(lastSavedFilePath.value)
                                if (file.exists()) {
                                    try {
                                        val authority = "${context.packageName}.fileprovider"
                                        val uri = FileProvider.getUriForFile(context, authority, file)

                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = when {
                                                lastSavedFileName.value.endsWith(".wav") -> "audio/wav"
                                                lastSavedFileName.value.endsWith(".flac") -> "audio/flac"
                                                lastSavedFileName.value.endsWith(".mp3") -> "audio/mpeg"
                                                lastSavedFileName.value.endsWith(".m4a") -> "audio/mp4"
                                                else -> "audio/*"
                                            }
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(shareIntent, "发送音频文件"))
                                    } catch (e: Exception) {
                                        Toast.makeText(context, "分享失败: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    Toast.makeText(context, "文件不存在", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp),
                            shape = RoundedCornerShape(21.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFFF3C55),
                                contentColor = Color.White
                            )
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = "分享文件",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }

                        Button(
                            onClick = {
                                previewPlayer.value?.release()
                                previewPlayer.value = null
                                isPreviewPlaying = false
                                showShareDialog.value = false
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp),
                            shape = RoundedCornerShape(21.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White.copy(alpha = 0.15f),
                                contentColor = Color.White
                            )
                        ) {
                            Text(
                                text = "我知道了",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }

                    // Release preview player on Dialog exit
                    DisposableEffect(Unit) {
                        onDispose {
                            previewPlayer.value?.release()
                        }
                    }
                }
            }
        }
    }

    if (isProcessingAudio.value) {
        Dialog(onDismissRequest = {}) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xFF1C1C1E),
                modifier = Modifier
                    .width(240.dp)
                    .padding(16.dp),
                shadowElevation = 8.dp
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    CircularProgressIndicator(
                        color = Color(0xFFFF4D4D),
                        modifier = Modifier.size(48.dp)
                    )
                    Text(
                        text = "正在保存并处理音频...",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }

    }

// Background AudioRecorder instance references to handle background state safely
private var activeAudioRecord: AudioRecord? = null
private var activeRecordJob: Job? = null
private var activeAec: android.media.audiofx.AcousticEchoCanceler? = null
private var activeNs: android.media.audiofx.NoiseSuppressor? = null

/**
 * Starts audio recording on a background Dispatcher.IO thread.
 */
private fun startAudioRecording(
    context: Context,
    tempFile: File,
    isRecordingState: MutableState<Boolean>,
    isRecordingPausedState: androidx.compose.runtime.State<Boolean>,
    currentAmplitude: MutableState<Float>,
    getCurrentPosition: () -> Long,
    scoreEngine: com.example.kore.midi.MidiScoreEngine?,
    onScoreUpdated: (com.example.kore.midi.ScoreResult, Float) -> Unit
) {
    val prefs = context.getSharedPreferences("kore_prefs", Context.MODE_PRIVATE)
    val sampleRate = prefs.getInt("audio_sample_rate", 44100)
    val channelConfig = AudioFormat.CHANNEL_IN_MONO
    val audioFormat = AudioFormat.ENCODING_PCM_16BIT
    val minBufferSize = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)
    val bufferSize = (minBufferSize * 2).coerceAtLeast(2048)

    if (ActivityCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
        isRecordingState.value = false
        return
    }

    try {
        // Stop any old recording if running
        activeAudioRecord?.stop()
        activeAudioRecord?.release()
        activeRecordJob?.cancel()

        val recordInstance = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            sampleRate,
            channelConfig,
            audioFormat,
            bufferSize
        )
        activeAudioRecord = recordInstance
        recordInstance.startRecording()

        // Enable Acoustic Echo Canceler and Noise Suppressor
        try {
            if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) {
                activeAec = android.media.audiofx.AcousticEchoCanceler.create(recordInstance.audioSessionId)?.apply {
                    enabled = true
                }
            }
            if (android.media.audiofx.NoiseSuppressor.isAvailable()) {
                activeNs = android.media.audiofx.NoiseSuppressor.create(recordInstance.audioSessionId)?.apply {
                    enabled = true
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        val mainHandler = Handler(Looper.getMainLooper())
        activeRecordJob = CoroutineScope(Dispatchers.IO).launch {
            val buffer = ByteArray(bufferSize)
            val maxAnalysisSamples = 2048
            val analysisSamples = FloatArray(maxAnalysisSamples)
            val pitchDetector = com.example.kore.midi.YinPitchDetector(maxAnalysisSamples)
            val audioTimestamp = AudioTimestamp()
            var totalFramesRead = 0L
            try {
                tempFile.outputStream().use { fos ->
                    while (isRecordingState.value) {
                        val readBytes = recordInstance.read(buffer, 0, buffer.size)
                        if (readBytes > 0) {
                            val readCompletedNanos = System.nanoTime()
                            val framesRead = readBytes / 2
                            totalFramesRead += framesRead
                            val analysisSampleCount = framesRead.coerceAtMost(maxAnalysisSamples)
                            val analysisStartSample = framesRead - analysisSampleCount
                            val analysisFrameDurationMs =
                                analysisSampleCount.toDouble() * 1000.0 / sampleRate.toDouble()
                            val analysisCenterFrame = totalFramesRead - analysisSampleCount / 2L

                            var sampleCenterNanos = readCompletedNanos -
                                (analysisFrameDurationMs * 500_000.0).toLong()
                            if (recordInstance.getTimestamp(
                                    audioTimestamp,
                                    AudioTimestamp.TIMEBASE_MONOTONIC
                                ) == AudioRecord.SUCCESS
                            ) {
                                val frameOffset = analysisCenterFrame - audioTimestamp.framePosition
                                val timestampCandidate = audioTimestamp.nanoTime +
                                    (frameOffset.toDouble() * 1_000_000_000.0 / sampleRate).toLong()
                                if (kotlin.math.abs(timestampCandidate - readCompletedNanos) <= 2_000_000_000L) {
                                    sampleCenterNanos = timestampCandidate
                                }
                            }

                            if (!isRecordingPausedState.value) {
                                fos.write(buffer, 0, readBytes)

                                // Real-time amplitude calculation for visual animations (16-bit PCM Mono)
                                var maxAmp = 0
                                for (i in 0 until readBytes step 2) {
                                    if (i + 1 < readBytes) {
                                        val sample = (buffer[i + 1].toInt() shl 8) or (buffer[i].toInt() and 0xff)
                                        val sampleIndex = i / 2
                                        if (sampleIndex >= analysisStartSample) {
                                            val absSample = kotlin.math.abs(sample)
                                            if (absSample > maxAmp) {
                                                maxAmp = absSample
                                            }
                                            analysisSamples[sampleIndex - analysisStartSample] =
                                                sample.toFloat() / 32768.0f
                                        }
                                    }
                                }
                                // Smoothly assign max amplitude
                                val ampNormalized = maxAmp.toFloat() / 32768.0f

                                // Lower threshold: from 0.02f to 0.004f, ensuring extremely fast onset response
                                val userHz = if (ampNormalized < 0.004f) {
                                    -1f
                                } else {
                                    pitchDetector.detect(
                                        samples = analysisSamples,
                                        sampleCount = analysisSampleCount,
                                        sampleRate = sampleRate
                                    )
                                }

                                // Direct float pitch calculation, independent of standard MIDI note ranges
                                val userPitchFloatVal = if (userHz > 0f) {
                                    (12.0 * Math.log(userHz.toDouble() / 440.0) / Math.log(2.0) + 69.0).toFloat()
                                } else {
                                    -1f
                                }
                                
                                mainHandler.post {
                                    currentAmplitude.value = ampNormalized.coerceIn(0f, 1f)
                                    if (scoreEngine != null &&
                                        isRecordingState.value &&
                                        !isRecordingPausedState.value
                                    ) {
                                        val elapsedSinceSampleMs =
                                            ((System.nanoTime() - sampleCenterNanos).coerceAtLeast(0L) /
                                                1_000_000.0)
                                        val playerPositionAtSampleMs =
                                            (getCurrentPosition() - elapsedSinceSampleMs)
                                                .toLong()
                                                .coerceAtLeast(0L)
                                        val result = scoreEngine.evaluatePitchRealTime(
                                            currentPlayTimeMs = playerPositionAtSampleMs,
                                            userHz = userHz,
                                            analyzedFrameDurationMs = analysisFrameDurationMs
                                        )
                                        onScoreUpdated(result, userPitchFloatVal)
                                    }
                                }
                            } else {
                                mainHandler.post { currentAmplitude.value = 0f }
                            }
                        } else if (readBytes < 0) {
                            break
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    } catch (e: Exception) {
        e.printStackTrace()
        isRecordingState.value = false
        Toast.makeText(context, "录音初始化失败: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Stops background AudioRecord and processes PCM with latency compensation to output a final encoded file.
 */
private fun stopRecordingAndSave(
    context: Context,
    tempFile: File,
    song: String,
    user: String,
    latency: Int,
    currentAmplitude: MutableState<Float>,
    onSaveComplete: (File, String) -> Unit,
    onSaveError: () -> Unit = {}
) {
    // Release recorder
    try {
        activeAudioRecord?.stop()
        activeAudioRecord?.release()
        activeAudioRecord = null
    } catch (e: Exception) {
        e.printStackTrace()
    }
    // Release AEC / NS
    try {
        activeAec?.release()
        activeAec = null
        activeNs?.release()
        activeNs = null
    } catch (e: Exception) {
        e.printStackTrace()
    }
    activeRecordJob?.cancel()
    activeRecordJob = null

    // Reset amplitude gauge
    currentAmplitude.value = 0f

    val prefs = context.getSharedPreferences("kore_prefs", Context.MODE_PRIVATE)
    val sampleRate = prefs.getInt("audio_sample_rate", 44100)
    val audioFormat = prefs.getString("audio_format", "M4A") ?: "M4A"
    val audioBitrate = prefs.getInt("audio_bitrate", 256000)

    val songNameClean = sanitizeFileName(song.ifEmpty { "那声再见从未走远" })
    val userNameClean = sanitizeFileName(user.ifEmpty { "张大爷" })
    val sdf = SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault())
    val dateStr = sdf.format(Date())
    
    val extension = when (audioFormat) {
        "WAV" -> "wav"
        "FLAC" -> "flac"
        "MP3" -> "mp3"
        "M4A" -> "m4a"
        else -> "m4a"
    }
    val finalFileName = "${songNameClean}_${userNameClean}_$dateStr.$extension"

    val recordsDir = File(context.getExternalFilesDir(null), "Records")
    if (!recordsDir.exists()) {
        recordsDir.mkdirs()
    }
    val outFile = File(recordsDir, finalFileName)

    // Calculate latency skip bytes (16-bit Mono = 2 bytes per sample)
    val bytesPerSample = 2
    val bytesPerSecond = sampleRate * 1 * bytesPerSample
    val skipBytes = ((latency.toFloat() / 1000f) * bytesPerSecond).toInt()
    val alignedSkipBytes = (skipBytes / 2) * 2

    // Save and encode in IO thread
    CoroutineScope(Dispatchers.IO).launch {
        try {
            encodePcmToFormat(
                tempRawFile = tempFile,
                outFile = outFile,
                alignedSkipBytes = alignedSkipBytes,
                sampleRate = sampleRate,
                audioFormat = audioFormat,
                bitrate = audioBitrate,
                context = context
            )
            withContext(Dispatchers.Main) {
                onSaveComplete(outFile, finalFileName)
            }
        } catch (e: Exception) {
            e.printStackTrace()
            withContext(Dispatchers.Main) {
                Toast.makeText(context, "音频处理失败: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                onSaveError()
            }
        }
    }
}

/**
 * Encodes dynamic PCM raw data into WAV, FLAC, MP3, or M4A formats using native MediaCodec APIs.
 */
private fun encodePcmToFormat(
    tempRawFile: File,
    outFile: File,
    alignedSkipBytes: Int,
    sampleRate: Int,
    audioFormat: String,
    bitrate: Int,
    context: Context
) {
    if (audioFormat == "WAV") {
        val rawDataLength = tempRawFile.length()
        val remainingDataLength = (rawDataLength - alignedSkipBytes).coerceAtLeast(0L)
        java.io.BufferedOutputStream(outFile.outputStream()).use { out ->
            writeWavHeader(out, 1, sampleRate, 16, remainingDataLength)
            java.io.BufferedInputStream(tempRawFile.inputStream()).use { input ->
                if (alignedSkipBytes > 0) {
                    input.skip(alignedSkipBytes.toLong())
                }
                input.copyTo(out)
            }
        }
        return
    }

    var formatToEncode = audioFormat
    var bitrateToUse = bitrate
    var codec: MediaCodec? = null
    var muxer: MediaMuxer? = null
    var useMuxer = false

    try {
        if (formatToEncode == "MP3") {
            try {
                codec = MediaCodec.createEncoderByType("audio/mpeg")
            } catch (e: Exception) {
                formatToEncode = "M4A"
                bitrateToUse = 256000
                CoroutineScope(Dispatchers.Main).launch {
                    Toast.makeText(context, "当前设备不支持原生MP3编码，已自动启用M4A(256kbps)高音质编码", Toast.LENGTH_LONG).show()
                }
            }
        }

        if (formatToEncode == "M4A") {
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            useMuxer = true
        } else if (formatToEncode == "FLAC") {
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_FLAC)
        }

        val mime = when (formatToEncode) {
            "M4A" -> MediaFormat.MIMETYPE_AUDIO_AAC
            "FLAC" -> MediaFormat.MIMETYPE_AUDIO_FLAC
            "MP3" -> "audio/mpeg"
            else -> MediaFormat.MIMETYPE_AUDIO_AAC
        }

        val mediaFormat = MediaFormat.createAudioFormat(mime, sampleRate, 1)
        if (formatToEncode == "M4A") {
            mediaFormat.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            mediaFormat.setInteger(MediaFormat.KEY_BIT_RATE, bitrateToUse)
        } else if (formatToEncode == "MP3") {
            mediaFormat.setInteger(MediaFormat.KEY_BIT_RATE, bitrateToUse)
        } else if (formatToEncode == "FLAC") {
            mediaFormat.setInteger(MediaFormat.KEY_FLAC_COMPRESSION_LEVEL, 5)
        }

        mediaFormat.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1024 * 16)

        codec!!.configure(mediaFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    } catch (e: Exception) {
        e.printStackTrace()
        CoroutineScope(Dispatchers.Main).launch {
            Toast.makeText(context, "编码器初始化失败，已自动保存为无损WAV格式", Toast.LENGTH_SHORT).show()
        }
        val rawDataLength = tempRawFile.length()
        val remainingDataLength = (rawDataLength - alignedSkipBytes).coerceAtLeast(0L)
        java.io.BufferedOutputStream(outFile.outputStream()).use { out ->
            writeWavHeader(out, 1, sampleRate, 16, remainingDataLength)
            java.io.BufferedInputStream(tempRawFile.inputStream()).use { input ->
                if (alignedSkipBytes > 0) {
                    input.skip(alignedSkipBytes.toLong())
                }
                input.copyTo(out)
            }
        }
        return
    }

    var outStream: OutputStream? = null
    var trackIndex = -1
    var muxerStarted = false

    if (useMuxer) {
        try {
            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    } else {
        outStream = java.io.BufferedOutputStream(outFile.outputStream())
    }

    val bufferInfo = MediaCodec.BufferInfo()
    val pcmInput = java.io.BufferedInputStream(tempRawFile.inputStream())
    if (alignedSkipBytes > 0) {
        pcmInput.skip(alignedSkipBytes.toLong())
    }

    val inputBuffer = ByteArray(4096)
    var isPcmEof = false
    var isEncoderEof = false
    var presentationTimeUs = 0L

    try {
        while (!isEncoderEof) {
            var madeProgress = false

            if (!isPcmEof) {
                val inputIndex = codec.dequeueInputBuffer(0)
                if (inputIndex >= 0) {
                    val codecBuffer = codec.getInputBuffer(inputIndex)
                    if (codecBuffer != null) {
                        codecBuffer.clear()
                        val bytesRead = pcmInput.read(inputBuffer)
                        if (bytesRead <= 0) {
                            isPcmEof = true
                            codec.queueInputBuffer(
                                inputIndex, 0, 0, presentationTimeUs,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                        } else {
                            codecBuffer.put(inputBuffer, 0, bytesRead)
                            codec.queueInputBuffer(
                                inputIndex, 0, bytesRead, presentationTimeUs, 0
                            )
                            val numSamples = bytesRead / 2 // 16-bit Mono = 2 bytes per sample
                            presentationTimeUs += (numSamples.toLong() * 1000000L) / sampleRate
                        }
                        madeProgress = true
                    }
                }
            }

            val outputIndex = codec.dequeueOutputBuffer(bufferInfo, 0)
            if (outputIndex >= 0) {
                val outBuffer = codec.getOutputBuffer(outputIndex)
                if (outBuffer != null) {
                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                        if (formatToEncode == "FLAC") {
                            outStream!!.write("fLaC".toByteArray(Charsets.US_ASCII))
                            outStream.write(byteArrayOf(0x80.toByte(), 0x00, 0x00, 0x22))
                            val csd = ByteArray(bufferInfo.size)
                            outBuffer.position(bufferInfo.offset)
                            outBuffer.get(csd)
                            outStream.write(csd)
                        }
                    } else if (bufferInfo.size > 0) {
                        outBuffer.position(bufferInfo.offset)
                        outBuffer.limit(bufferInfo.offset + bufferInfo.size)

                        if (useMuxer) {
                            if (muxerStarted) {
                                muxer!!.writeSampleData(trackIndex, outBuffer, bufferInfo)
                            }
                        } else {
                            val data = ByteArray(bufferInfo.size)
                            outBuffer.get(data)
                            outStream!!.write(data)
                        }
                    }
                }
                codec.releaseOutputBuffer(outputIndex, false)

                if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                    isEncoderEof = true
                }
                madeProgress = true
            } else if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (useMuxer) {
                    val newFormat = codec.outputFormat
                    trackIndex = muxer!!.addTrack(newFormat)
                    muxer.start()
                    muxerStarted = true
                }
                madeProgress = true
            }

            if (!madeProgress) {
                try {
                    Thread.sleep(1)
                } catch (e: InterruptedException) {
                    // Ignore
                }
            }
        }
    } finally {
        try {
            pcmInput.close()
        } catch (e: Exception) {}

        try {
            codec.stop()
            codec.release()
        } catch (e: Exception) {}

        if (useMuxer) {
            try {
                if (muxerStarted) {
                    muxer!!.stop()
                }
                muxer!!.release()
            } catch (e: Exception) {}
        } else {
            try {
                outStream?.flush()
                outStream?.close()
            } catch (e: Exception) {}
        }
    }
}

/**
 * Standard 44-byte canonical PCM WAV header.
 */
private fun writeWavHeader(
    out: OutputStream,
    channels: Int,
    sampleRate: Int,
    bitsPerSample: Int,
    dataLength: Long
) {
    val totalLength = 36 + dataLength
    val byteRate = sampleRate * channels * bitsPerSample / 8
    val blockAlign = channels * bitsPerSample / 8

    val header = ByteArray(44)
    header[0] = 'R'.code.toByte() // RIFF
    header[1] = 'I'.code.toByte()
    header[2] = 'F'.code.toByte()
    header[3] = 'F'.code.toByte()

    // Chunk size
    header[4] = (totalLength and 0xffL).toByte()
    header[5] = ((totalLength shr 8) and 0xffL).toByte()
    header[6] = ((totalLength shr 16) and 0xffL).toByte()
    header[7] = ((totalLength shr 24) and 0xffL).toByte()

    header[8] = 'W'.code.toByte() // WAVE
    header[9] = 'A'.code.toByte()
    header[10] = 'V'.code.toByte()
    header[11] = 'E'.code.toByte()

    header[12] = 'f'.code.toByte() // 'fmt ' subchunk
    header[13] = 'm'.code.toByte()
    header[14] = 't'.code.toByte()
    header[15] = ' '.code.toByte()

    header[16] = 16 // Subchunk1Size (16 for PCM)
    header[17] = 0
    header[18] = 0
    header[19] = 0

    header[20] = 1 // AudioFormat (1 = PCM)
    header[21] = 0

    header[22] = channels.toByte() // NumChannels
    header[23] = 0

    // SampleRate
    header[24] = (sampleRate and 0xff).toByte()
    header[25] = ((sampleRate shr 8) and 0xff).toByte()
    header[26] = ((sampleRate shr 16) and 0xff).toByte()
    header[27] = ((sampleRate shr 24) and 0xff).toByte()

    // ByteRate
    header[28] = (byteRate and 0xff).toByte()
    header[29] = ((byteRate shr 8) and 0xff).toByte()
    header[30] = ((byteRate shr 16) and 0xff).toByte()
    header[31] = ((byteRate shr 24) and 0xff).toByte()

    header[32] = blockAlign.toByte() // BlockAlign
    header[33] = 0

    header[34] = bitsPerSample.toByte() // Bits per sample
    header[35] = 0

    header[36] = 'd'.code.toByte() // 'data' chunk header
    header[37] = 'a'.code.toByte()
    header[38] = 't'.code.toByte()
    header[39] = 'a'.code.toByte()

    // Data size in bytes
    header[40] = (dataLength and 0xffL).toByte()
    header[41] = ((dataLength shr 8) and 0xffL).toByte()
    header[42] = ((dataLength shr 16) and 0xffL).toByte()
    header[43] = ((dataLength shr 24) and 0xffL).toByte()

    out.write(header, 0, 44)
}

/**
 * Sanitizes name strings to construct safe filenames across all device types.
 */
private fun sanitizeFileName(name: String): String {
    return name.replace("[\\\\/:*?\"<>|\\s]".toRegex(), "_")
}

/**
 * Deciphers filename representation from a picked file content URI.
 */
private fun getFileNameFromUri(context: Context, uri: Uri): String {
    var result: String? = null
    if (uri.scheme == "content") {
        val cursor = context.contentResolver.query(uri, null, null, null, null)
        cursor?.use {
            if (it.moveToFirst()) {
                val index = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (index != -1) {
                    result = it.getString(index)
                }
            }
        }
    }
    if (result == null) {
        result = uri.path
        val cut = result?.lastIndexOf('/') ?: -1
        if (cut != -1) {
            result = result?.substring(cut + 1)
        }
    }
    val extIndex = result?.lastIndexOf('.') ?: -1
    return if (extIndex != -1) {
        result?.substring(0, extIndex) ?: "未知歌曲"
    } else {
        result ?: "未知歌曲"
    }
}

@Composable
private fun PlaybackSeekBar(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier
) {
    val rangeStart = valueRange.start
    val rangeEnd = valueRange.endInclusive
    val rangeLength = (rangeEnd - rangeStart).coerceAtLeast(0f)
    val coercedValue = value.coerceIn(rangeStart, rangeEnd)
    val progress = if (rangeLength > 0f) {
        (coercedValue - rangeStart) / rangeLength
    } else {
        0f
    }
    val currentOnValueChange by rememberUpdatedState(onValueChange)

    Canvas(
        modifier = modifier
            .height(40.dp)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(coercedValue, valueRange)
                setProgress { targetValue ->
                    val newValue = targetValue.coerceIn(rangeStart, rangeEnd)
                    val changed = newValue != coercedValue
                    if (changed) currentOnValueChange(newValue)
                    changed
                }
            }
            .pointerInput(rangeStart, rangeEnd) {
                val thumbRadius = 7.dp.toPx()
                val trackWidth = (size.width - thumbRadius * 2f).coerceAtLeast(1f)

                fun updateValue(positionX: Float) {
                    val fraction = ((positionX - thumbRadius) / trackWidth).coerceIn(0f, 1f)
                    currentOnValueChange(rangeStart + rangeLength * fraction)
                }

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    updateValue(down.position.x)
                    down.consume()

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        updateValue(change.position.x)
                        change.consume()
                    }
                }
            }
    ) {
        val thumbRadius = 7.dp.toPx()
        val trackStroke = 4.dp.toPx()
        val startX = thumbRadius
        val endX = (size.width - thumbRadius).coerceAtLeast(startX)
        val centerY = size.height / 2f
        val thumbX = startX + (endX - startX) * progress.coerceIn(0f, 1f)

        drawLine(
            color = Color.Gray.copy(alpha = 0.5f),
            start = Offset(startX, centerY),
            end = Offset(endX, centerY),
            strokeWidth = trackStroke,
            cap = StrokeCap.Round
        )
        if (thumbX > startX) {
            drawLine(
                color = Color.White,
                start = Offset(startX, centerY),
                end = Offset(thumbX, centerY),
                strokeWidth = trackStroke,
                cap = StrokeCap.Round
            )
        }
        drawCircle(
            color = Color.White,
            radius = thumbRadius,
            center = Offset(thumbX, centerY)
        )
    }
}

/**
 * Prepares milliseconds duration strings.
 */
private fun formatTime(ms: Long): String {
    val totalSeconds = (ms / 1000).toInt()
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds)
}

/**
 * Automatically estimates round-trip hardware audio latency.
 * First checks if a user-calibrated latency exists for the active audio route.
 * Otherwise, uses a high-precision dynamic hardware query fallback.
 */
private fun estimateAudioLatency(context: Context): Int {
    // 1. 优先采用用户手动回声校准测得的延迟值
    val calibrated = AudioCalibrator.getCalibratedLatency(context)
    if (calibrated > 0) {
        return calibrated
    }

    // 2. 无校准值时，通过系统底层硬件缓冲区与采样率动态估算
    val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val activeRoute = AudioCalibrator.getActiveRoute(context)

    // 读取系统原生低延迟缓冲区大小与采样率
    val framesPerBufferStr = audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)
    val sampleRateStr = audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)
    val framesPerBuffer = framesPerBufferStr?.toIntOrNull() ?: 256
    val sampleRate = sampleRateStr?.toIntOrNull() ?: 44100
    
    // 计算单次缓冲区持续时长（毫秒）
    val bufferDurationMs = (framesPerBuffer.toFloat() / sampleRate.toFloat()) * 1000f
    
    // 音频管线通常存在 2.5 倍缓冲深度（双缓冲 + 系统混音器缓存）
    val hardwareBufferLatencyMs = (bufferDurationMs * 2.5f).toInt()

    return when {
        activeRoute == "wired" -> (hardwareBufferLatencyMs + 15).coerceIn(35, 80) // 有线耳机典型值 40-55ms
        activeRoute == "bluetooth" -> 220 // 蓝牙音频协议栈缓存无法预测且波动大，默认使用 220ms 安全估算
        else -> (hardwareBufferLatencyMs + 25).coerceIn(50, 110) // 扬声器外放典型值 65-85ms
    }
}

@Composable
fun SettingsScreen(
    context: Context,
    prefs: android.content.SharedPreferences,
    showCalibrationDialog: MutableState<Boolean>,
    isCalibrating: MutableState<Boolean>,
    calibrationResult: MutableState<Int?>,
    calibrationError: MutableState<String?>,
    coroutineScope: CoroutineScope,
    debugPitchMode: MutableState<Boolean>,
    modifier: Modifier = Modifier,
    onBack: () -> Unit
) {
    val scrollState = rememberScrollState()
    val sampleRateState = remember { mutableStateOf(prefs.getInt("audio_sample_rate", 44100)) }
    val audioFormatState = remember { mutableStateOf(prefs.getString("audio_format", "M4A") ?: "M4A") }
    val audioBitrateState = remember { mutableStateOf(prefs.getInt("audio_bitrate", 256000)) }
    
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF121214))
    ) {
        // 1. Top Bar with back arrow
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .background(Color(0xFF0F0F12))
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.Default.ArrowBack,
                    contentDescription = "返回",
                    tint = Color.White
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "系统设置",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // Section 1: 音频延迟校准
            Text(
                text = "硬件设备校准",
                color = Color(0xFF8E8E93),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )

            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1C1C1E)),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "录音延迟对齐校准",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = Color.White
                        )
                    }

                    val activeRouteLabel = AudioCalibrator.getActiveRouteLabel(context)
                    var customLatency by remember(calibrationResult.value) {
                        mutableStateOf(AudioCalibrator.getCalibratedLatency(context))
                    }
                    var currentEstimate by remember(calibrationResult.value) {
                        mutableStateOf(estimateAudioLatency(context))
                    }

                    Text(
                        text = "当前通道：$activeRouteLabel\n当前延迟：${currentEstimate}毫秒" + 
                               if (customLatency > 0) " (已手动校准)" else " (系统智能估算)",
                        fontSize = 12.sp,
                        color = Color.LightGray,
                        lineHeight = 18.sp
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                showCalibrationDialog.value = true
                                isCalibrating.value = true
                                calibrationError.value = null
                                calibrationResult.value = null
                                coroutineScope.launch {
                                    try {
                                        delay(500)
                                        val delay = AudioCalibrator.calibrate(context)
                                        calibrationResult.value = delay
                                    } catch (e: Exception) {
                                        calibrationError.value = e.message ?: "未知错误"
                                    } finally {
                                        isCalibrating.value = false
                                    }
                                }
                            },
                            modifier = Modifier.weight(1.4f),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("开始校准 Beep", fontSize = 12.sp)
                        }

                        if (customLatency > 0) {
                            OutlinedButton(
                                onClick = {
                                    AudioCalibrator.clearCalibratedLatency(context)
                                    customLatency = -1
                                    currentEstimate = estimateAudioLatency(context)
                                    Toast.makeText(context, "已恢复系统默认延迟估算", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                            ) {
                                Text("恢复默认", fontSize = 12.sp)
                            }
                        }
                    }
                    
                    Text(
                        text = "提示：测试时请摘下耳机，将喇叭贴近麦克风，确保环境安静并调大音量。",
                        fontSize = 11.sp,
                        color = Color.Gray,
                        lineHeight = 15.sp
                    )
                }
            }

            // Section 3: 音频导出格式
            Text(
                text = "音频导出格式",
                color = Color(0xFF8E8E93),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )

            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1C1C1E)),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // 1. 录音采样率
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("录音采样率", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text("高动态采样保证音质", color = Color.Gray, fontSize = 11.sp)
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(44100, 48000).forEach { rate ->
                                val isSelected = sampleRateState.value == rate
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (isSelected) MaterialTheme.colorScheme.primary else Color(0xFF2C2C2E))
                                        .clickable {
                                            sampleRateState.value = rate
                                            prefs.edit().putInt("audio_sample_rate", rate).apply()
                                        }
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "${rate} Hz",
                                        color = if (isSelected) Color.Black else Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = Color(0xFF2C2C2E))

                    // 2. 保存文件格式
                    val showBitrate = audioFormatState.value == "MP3" || audioFormatState.value == "M4A"

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("保存文件格式", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text("WAV/FLAC 无损，MP3/M4A 压缩", color = Color.Gray, fontSize = 11.sp)
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf("WAV", "FLAC", "MP3", "M4A").forEach { fmt ->
                                val isSelected = audioFormatState.value == fmt
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (isSelected) MaterialTheme.colorScheme.primary else Color(0xFF2C2C2E))
                                        .clickable {
                                            audioFormatState.value = fmt
                                            prefs.edit().putString("audio_format", fmt).apply()
                                        }
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = fmt,
                                        color = if (isSelected) Color.Black else Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = Color(0xFF2C2C2E))

                    // 3. 保存文件码率
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("保存文件码率", color = if (showBitrate) Color.White else Color.Gray, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = if (showBitrate) "高码率提供更高保真度" else "无损格式，无需配置码率",
                            color = Color.Gray,
                            fontSize = 11.sp
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(128000 to "128k", 192000 to "192k", 256000 to "256k", 320000 to "320k").forEach { (rateVal, label) ->
                                val isSelected = audioBitrateState.value == rateVal && showBitrate
                                val isEnabled = showBitrate
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(
                                            if (isSelected) MaterialTheme.colorScheme.primary 
                                            else if (isEnabled) Color(0xFF2C2C2E) 
                                            else Color(0xFF1C1C1E)
                                        )
                                        .border(
                                            width = 1.dp,
                                            color = if (isEnabled && !isSelected) Color(0xFF3A3A3C) else Color.Transparent,
                                            shape = RoundedCornerShape(6.dp)
                                        )
                                        .clickable(enabled = isEnabled) {
                                            audioBitrateState.value = rateVal
                                            prefs.edit().putInt("audio_bitrate", rateVal).apply()
                                        }
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        color = if (isSelected) Color.Black 
                                               else if (isEnabled) Color.White 
                                               else Color.DarkGray,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = Color(0xFF2C2C2E))

                    // 4. 耳机返听音量偏置
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("耳机返听音量偏置", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("校准耳返监听增益", color = Color.Gray, fontSize = 11.sp)
                            }
                            Text("0.0 dB (无偏置)", color = Color.LightGray, fontSize = 12.sp)
                        }
                        Slider(
                            value = 0.5f,
                            onValueChange = {},
                            enabled = false,
                            colors = SliderDefaults.colors(
                                disabledThumbColor = Color.Gray,
                                disabledActiveTrackColor = Color.DarkGray
                            )
                        )

                        HorizontalDivider(color = Color(0xFF2C2C2E))

                        // 5. 音符校准模式
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("音符校准模式", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("返回主界面后显示期望音符、用户音高和偏差", color = Color.Gray, fontSize = 11.sp)
                            }
                            Switch(
                                checked = debugPitchMode.value,
                                onCheckedChange = { isChecked ->
                                    debugPitchMode.value = isChecked
                                    prefs.edit().putBoolean("debug_pitch_mode", isChecked).apply()
                                    if (isChecked) {
                                        Toast.makeText(context, "已开启，返回主界面查看音符校准面板", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(32.dp))
        }
    }
}

@Composable
fun WorksManagementScreen(
    context: Context,
    modifier: Modifier = Modifier,
    onBack: () -> Unit
) {
    val currentLocale = LocalConfiguration.current.locales[0]
    val coroutineScope = rememberCoroutineScope()
    val recordsDir = remember { File(context.getExternalFilesDir(null), "Records") }
    val refreshTrigger = remember { mutableStateOf(0) }
    val worksList = remember { mutableStateListOf<File>() }
    val isLoading = remember { mutableStateOf(true) }

    // MediaPlayer state
    var activePlayingFile by remember { mutableStateOf<File?>(null) }
    val mediaPlayer = remember { mutableStateOf<MediaPlayer?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    val currentPosition = remember { mutableLongStateOf(0L) }
    val duration = remember { mutableLongStateOf(0L) }
    var showPlayerDialog by remember { mutableStateOf(false) }

    // Deletion Dialog state
    var fileToDelete by remember { mutableStateOf<File?>(null) }

    // Real-time progress updater loop
    LaunchedEffect(activePlayingFile, isPlaying) {
        if (isPlaying && activePlayingFile != null) {
            while (isPlaying) {
                mediaPlayer.value?.let { mp ->
                    try {
                        if (mp.isPlaying) {
                            currentPosition.longValue = mp.currentPosition.toLong()
                            duration.longValue = mp.duration.toLong()
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
                delay(200)
            }
        }
    }

    // Load files
    LaunchedEffect(refreshTrigger.value) {
        isLoading.value = true
        withContext(Dispatchers.IO) {
            if (!recordsDir.exists()) {
                recordsDir.mkdirs()
            }
            val files = recordsDir.listFiles()?.filter { file ->
                file.isFile && (
                    file.extension.lowercase() == "wav" ||
                    file.extension.lowercase() == "flac" ||
                    file.extension.lowercase() == "mp3" ||
                    file.extension.lowercase() == "m4a"
                )
            }?.sortedByDescending { it.lastModified() } ?: emptyList()
            
            withContext(Dispatchers.Main) {
                worksList.clear()
                worksList.addAll(files)
                isLoading.value = false
            }
        }
    }

    // Release MediaPlayer when screen is disposed
    DisposableEffect(Unit) {
        onDispose {
            mediaPlayer.value?.release()
            mediaPlayer.value = null
        }
    }

    // Playback control helper
    fun startPlaybackAndOpenDialog(file: File) {
        if (activePlayingFile == file && mediaPlayer.value != null) {
            showPlayerDialog = true
        } else {
            try {
                mediaPlayer.value?.release()
                val newPlayer = MediaPlayer().apply {
                    setDataSource(file.absolutePath)
                    prepare()
                    start()
                    setOnCompletionListener {
                        isPlaying = false
                        activePlayingFile = null
                        showPlayerDialog = false
                    }
                }
                mediaPlayer.value = newPlayer
                activePlayingFile = file
                isPlaying = true
                currentPosition.longValue = 0L
                duration.longValue = newPlayer.duration.toLong()
                showPlayerDialog = true
            } catch (e: Exception) {
                Toast.makeText(context, "播放失败: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                isPlaying = false
                activePlayingFile = null
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF121214))
    ) {
        // 1. Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .background(Color(0xFF0F0F12))
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = {
                mediaPlayer.value?.stop()
                onBack()
            }) {
                Icon(
                    imageVector = Icons.Default.ArrowBack,
                    contentDescription = "返回",
                    tint = Color.White
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "作品管理",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        }

        // 2. Main content area
        if (isLoading.value) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        } else if (worksList.isEmpty()) {
            // Empty state
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.FolderOpen,
                    contentDescription = null,
                    tint = Color(0x33FFFFFF),
                    modifier = Modifier.size(80.dp)
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "暂无作品",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "您录制的作品将保存在这里，快去录制您的第一首歌曲吧！",
                    color = Color.Gray,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    lineHeight = 18.sp
                )
            }
        } else {
            // List of works
            val sdf = remember(currentLocale) {
                SimpleDateFormat("yyyy-MM-dd HH:mm", currentLocale)
            }
            
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                worksList.forEach { file ->
                    val isCurrentPlaying = activePlayingFile == file && isPlaying
                    val fileSizeMb = file.length().toFloat() / (1024f * 1024f)
                    val dateStr = sdf.format(Date(file.lastModified()))
                    val ext = file.extension.uppercase()
                    
                    // Format badge details
                    val isLossless = ext == "WAV" || ext == "FLAC"
                    val badgeText = if (isLossless) "无损" else "高保真"
                    val badgeColor = if (isLossless) Color(0xFF4CAF50) else Color(0xFF2196F3)

                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1C1C1E)),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // File Info Row
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    val displayName = file.nameWithoutExtension.replace("_", " ")
                                    Text(
                                        text = displayName,
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "$dateStr • ${String.format(currentLocale, "%.2f MB", fileSizeMb)}",
                                        color = Color.Gray,
                                        fontSize = 11.sp
                                    )
                                }
                                
                                // Format Badge
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(badgeColor.copy(alpha = 0.15f))
                                        .border(1.dp, badgeColor.copy(alpha = 0.3f), RoundedCornerShape(4.dp))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = "$badgeText $ext",
                                        color = badgeColor,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            // Action buttons row
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                // 1. Play button
                                Button(
                                    onClick = { startPlaybackAndOpenDialog(file) },
                                    modifier = Modifier.weight(1.2f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.secondary
                                    )
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = Color.White
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "播放试听",
                                        fontSize = 12.sp,
                                        color = Color.White
                                    )
                                }

                                // 2. Share button
                                Button(
                                    onClick = {
                                        try {
                                            val authority = "${context.packageName}.fileprovider"
                                            val uri = FileProvider.getUriForFile(context, authority, file)
                                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = when (ext.lowercase()) {
                                                    "wav" -> "audio/wav"
                                                    "flac" -> "audio/flac"
                                                    "mp3" -> "audio/mpeg"
                                                    "m4a" -> "audio/mp4"
                                                    else -> "audio/*"
                                                }
                                                putExtra(Intent.EXTRA_STREAM, uri)
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            context.startActivity(Intent.createChooser(shareIntent, "分享作品"))
                                        } catch (e: Exception) {
                                            Toast.makeText(context, "分享失败: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2C2C2E))
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Share,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = Color.White
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("分享", fontSize = 12.sp, color = Color.White)
                                }

                                // 3. Delete button
                                Button(
                                    onClick = { fileToDelete = file },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0x33FF4D4D))
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = Color(0xFFFF4D4D)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("删除", fontSize = 12.sp, color = Color(0xFFFF4D4D))
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(32.dp))
            }
        }
    }

    // 3. Double-check Deletion Dialog
    val fileToDeleteValue = fileToDelete
    if (fileToDeleteValue != null) {
        AlertDialog(
            onDismissRequest = { fileToDelete = null },
            title = { Text("确认删除", fontWeight = FontWeight.Bold) },
            text = { Text("确定要永久删除作品《${fileToDeleteValue.nameWithoutExtension.replace("_", " ")}》吗？此操作不可撤销。") },
            confirmButton = {
                Button(
                    onClick = {
                        if (activePlayingFile == fileToDeleteValue) {
                            mediaPlayer.value?.stop()
                            isPlaying = false
                            activePlayingFile = null
                        }
                        
                        try {
                            if (fileToDeleteValue.delete()) {
                                Toast.makeText(context, "作品已删除", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, "删除失败", Toast.LENGTH_SHORT).show()
                            }
                        } catch (e: Exception) {
                            Toast.makeText(context, "删除失败: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                        }
                        
                        fileToDelete = null
                        refreshTrigger.value += 1
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("确定删除")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { fileToDelete = null }) {
                    Text("取消")
                }
            }
        )
    }

    // 4. Simple Player Dialog with Draggable Slider
    if (showPlayerDialog && activePlayingFile != null) {
        var isDragging by remember { mutableStateOf(false) }
        var sliderDragValue by remember { mutableFloatStateOf(0f) }

        Dialog(onDismissRequest = {
            mediaPlayer.value?.stop()
            mediaPlayer.value?.release()
            mediaPlayer.value = null
            isPlaying = false
            activePlayingFile = null
            showPlayerDialog = false
        }) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xFF1C1C1E),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                shadowElevation = 8.dp
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = "作品试听",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    // Song Title
                    Text(
                        text = activePlayingFile!!.nameWithoutExtension.replace("_", " "),
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )

                    // Play/Pause Button and Draggable Slider Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(
                            onClick = {
                                val mp = mediaPlayer.value
                                if (mp != null) {
                                    if (isPlaying) {
                                        mp.pause()
                                        isPlaying = false
                                    } else {
                                        mp.start()
                                        isPlaying = true
                                    }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(28.dp)
                            )
                        }

                        Slider(
                            value = if (isDragging) sliderDragValue else currentPosition.longValue.toFloat(),
                            onValueChange = { newValue ->
                                isDragging = true
                                sliderDragValue = newValue
                            },
                            onValueChangeFinished = {
                                isDragging = false
                                mediaPlayer.value?.seekTo(sliderDragValue.toInt())
                                currentPosition.longValue = sliderDragValue.toLong()
                            },
                            valueRange = 0f..duration.longValue.toFloat().coerceAtLeast(1f),
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.primary,
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = Color.Gray.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Position / Duration Time Label
                    val displayPosition = if (isDragging) sliderDragValue.toLong() else currentPosition.longValue
                    Text(
                        text = "${formatTime(displayPosition)} / ${formatTime(duration.longValue)}",
                        color = Color.LightGray,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )

                    TextButton(
                        onClick = {
                            mediaPlayer.value?.stop()
                            mediaPlayer.value?.release()
                            mediaPlayer.value = null
                            isPlaying = false
                            activePlayingFile = null
                            showPlayerDialog = false
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("关闭", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

/**
 * 针对测试曲目生成标准的 MIDI 时间轴音符列表
 */
private fun generateStandardMidiTimeline(songTitle: String): List<com.example.kore.midi.StandardMidiNote> {
    val rawNotes = mutableListOf<com.example.kore.midi.RawMidiData>()
    if (songTitle == "那声再见从未走远") {
        // 那声再见从未走远 是一首 129 BPM 的歌曲
        // 构造一条从 tick 1920 (约 4.5 秒) 开始的主旋律轨道
        val pitches = listOf(
            60, 62, 64, 60, // C, D, E, C
            60, 62, 64, 60, // C, D, E, C
            64, 65, 67,     // E, F, G
            64, 65, 67,     // E, F, G
            67, 69, 67, 65, 64, 60, // G, A, G, F, E, C
            67, 69, 67, 65, 64, 60, // G, A, G, F, E, C
            60, 55, 60,     // C, G3, C
            60, 55, 60      // C, G3, C
        )
        
        var currentTick = 1920L // 从 4.46 秒左右开始
        var pitchIndex = 0
        while (currentTick < 180000L) {
            val pitch = pitches[pitchIndex % pitches.size]
            val durationTick = if (pitchIndex % 4 == 3) 960L else 480L // 混合使用四分与二分音符
            rawNotes.add(com.example.kore.midi.RawMidiData(currentTick, durationTick, pitch))
            currentTick += durationTick + 240L // 留一点短暂音符空隙
            pitchIndex++
        }
    } else {
        // 其他歌曲默认生成 C4 (60) 音高做简易比对
        var currentTick = 960L
        while (currentTick < 180000L) {
            rawNotes.add(com.example.kore.midi.RawMidiData(currentTick, 480L, 60))
            currentTick += 960L
        }
    }
    return com.example.kore.midi.MidiTimeConverter.convertTicksToMs(rawNotes, bpm = 129, ppq = 480)
}

/**
 * 将 MIDI 音标编号转换为唱名，如 60 -> C4
 */
private fun midiNoteToName(midi: Int): String {
    if (midi <= 0) return "-"
    val noteNames = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    val octave = (midi / 12) - 1
    val noteIndex = midi % 12
    return "${noteNames[noteIndex]}$octave"
}

/**
 * 优先从 assets 中加载物理 MIDI 并通过二进制解析器读取，如果不存在则退化为模拟数据
 */
private fun loadMidiTimeline(context: Context, songTitle: String): List<com.example.kore.midi.StandardMidiNote> {
    try {
        val fileName = "${songTitle}_m.mid"
        val assetsList = context.assets.list("test_streams") ?: emptyArray()
        if (assetsList.contains(fileName)) {
            val inputStream = context.assets.open("test_streams/$fileName")
            val parsedMidi = com.example.kore.midi.MidiFileParser.parseMidi(inputStream)
            if (parsedMidi.notes.isNotEmpty()) {
                android.util.Log.d("KoreMidi", "成功解析 MIDI 音符: $fileName, 共 ${parsedMidi.notes.size} 个音符")
                return com.example.kore.midi.MidiTimeConverter.convertTicksToMs(
                    rawNotes = parsedMidi.notes,
                    tempoEvents = parsedMidi.tempoEvents,
                    ppq = parsedMidi.ppq
                )
            } else {
                android.util.Log.e("KoreMidi", "MIDI 文件内容为空: $fileName")
            }
        } else {
            android.util.Log.e("KoreMidi", "未找到对应的 MIDI 资产文件: $fileName")
        }
    } catch (e: Exception) {
        android.util.Log.e("KoreMidi", "加载 MIDI 异常", e)
    }
    return emptyList()
}

/**
 * 音游化、全民K歌风格的横向滚动音谱比对组件
 */
@Composable
fun ScrollingPitchTimeline(
    currentPositionMs: Long,
    latencyMs: Int,
    midiTimeline: List<com.example.kore.midi.StandardMidiNote>,
    userPitch: Float, // 用户实时音高（带小数点的MIDI编号），若无发声则为 -1f
    pitchDeviation: Float,
    liveScore: Int,
    maxScore: Int, // 传入当前歌曲的总满分
    liveRating: com.example.kore.midi.ScoreState?,
    modifier: Modifier = Modifier
) {
    val isSinging = userPitch > 0f

    val tCorrectedForBall = currentPositionMs - latencyMs
    val currentNote = remember(tCorrectedForBall, midiTimeline) {
        midiTimeline.find {
            tCorrectedForBall >= it.startTimeMs && tCorrectedForBall < it.endTimeMs
        }
    }
    val adjustedUserPitch = if (isSinging && currentNote != null) {
        val pointDeviation = com.example.kore.midi.MidiScoreEngine.deviationFromSupportedOctavePoint(
            userPitch = userPitch.toDouble(),
            expectedPitch = currentNote.pitch
        )
        if (kotlin.math.abs(pointDeviation) <=
            com.example.kore.midi.MidiScoreEngine.GOOD_TOLERANCE_SEMITONES
        ) {
            currentNote.pitch + pointDeviation
        } else {
            userPitch
        }
    } else {
        userPitch
    }

    // 记住上一次有效的发声音高，静音时不重置回 65f 中间线
    var lastActiveUserPitch by remember { mutableFloatStateOf(65f) }
    if (isSinging) {
        lastActiveUserPitch = adjustedUserPitch
    }

    // 阻尼平滑音高指示小球的纵向动画
    val smoothUserPitch by animateFloatAsState(
        targetValue = lastActiveUserPitch,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "user_pitch_ball"
    )

    // 音高指示小球的渐显/渐隐
    val ballAlpha by animateFloatAsState(
        targetValue = if (isSinging) 1f else 0f,
        animationSpec = tween(durationMillis = 200),
        label = "ball_alpha"
    )

    Box(
        modifier = modifier
            .border(width = 1.dp, color = Color.White.copy(alpha = 0.08f))
            .padding(vertical = 4.dp)
    ) {
        androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
            val width = size.width
            val height = size.height

            // 音高范围 (D3 - G5)
            val minPitch = 50f
            val maxPitch = 80f
            val pitchRange = maxPitch - minPitch

            fun pitchToY(p: Float): Float {
                val fraction = (p - minPitch) / pitchRange
                // 保留上下内边距
                return height - (fraction.coerceIn(0f, 1f) * (height - 24f) + 12f)
            }

            // 1. 绘制音高横向参考线 (G3, C4, G4, C5)
            val refPitches = listOf(55f, 60f, 67f, 72f)
            refPitches.forEach { p ->
                val y = pitchToY(p)
                drawLine(
                    color = Color.White.copy(alpha = 0.05f),
                    start = androidx.compose.ui.geometry.Offset(0f, y),
                    end = androidx.compose.ui.geometry.Offset(width, y),
                    strokeWidth = 1.dp.toPx()
                )
            }

            // 2. 绘制左侧垂直“当前唱针线”（位于 20% 宽度处）
            val lineX = width * 0.2f
            drawLine(
                color = Color(0xFF6200EE).copy(alpha = 0.6f),
                start = androidx.compose.ui.geometry.Offset(lineX, 0f),
                end = androidx.compose.ui.geometry.Offset(lineX, height),
                strokeWidth = 2.dp.toPx()
            )

            // 唱针后方发光带
            drawRect(
                color = Color.White.copy(alpha = 0.02f),
                topLeft = androidx.compose.ui.geometry.Offset(lineX - 10f, 0f),
                size = androidx.compose.ui.geometry.Size(20f, height)
            )

            // 3. 绘制从右往左平移的音符条
            val tCorrected = currentPositionMs - latencyMs
            val pixelsPerMs = width / 3000f // 整个画布代表 3 秒的跨度

            midiTimeline.forEach { note ->
                val xStart = lineX + (note.startTimeMs - tCorrected) * pixelsPerMs
                val xEnd = lineX + (note.endTimeMs - tCorrected) * pixelsPerMs
                val noteWidth = xEnd - xStart

                if (xStart + noteWidth >= 0f && xStart <= width) {
                    val y = pitchToY(note.pitch.toFloat())
                    val barHeight = 8.dp.toPx()

                    // 仅匹配标准音及其高低八度三个离散点，不把八度之间视为有效范围。
                    val isCrossing = tCorrected >= note.startTimeMs && tCorrected < note.endTimeMs
                    
                    val isHit: Boolean
                    val isPerfect: Boolean
                    if (isCrossing && isSinging) {
                        val absDiff = kotlin.math.abs(
                            com.example.kore.midi.MidiScoreEngine.deviationFromSupportedOctavePoint(
                                userPitch = userPitch.toDouble(),
                                expectedPitch = note.pitch
                            )
                        )
                        isHit = absDiff <= com.example.kore.midi.MidiScoreEngine.GOOD_TOLERANCE_SEMITONES
                        isPerfect = absDiff <= com.example.kore.midi.MidiScoreEngine.PERFECT_TOLERANCE_SEMITONES
                    } else {
                        isHit = false
                        isPerfect = false
                    }

                    val barColor = if (isHit) {
                        // 唱准时高亮（Perfect为橙红，Good为金色）
                        if (isPerfect) Color(0xFFFF9500) else Color(0xFFFFCC00)
                    } else {
                        // 未唱/未来音符默认灰蓝色
                        Color(0xFF5A5F69).copy(alpha = 0.6f)
                    }

                    drawRoundRect(
                        color = barColor,
                        topLeft = androidx.compose.ui.geometry.Offset(xStart, y - barHeight / 2),
                        size = androidx.compose.ui.geometry.Size(noteWidth.coerceAtLeast(10f), barHeight),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(barHeight / 2, barHeight / 2)
                    )
                }
            }

            // 4. 绘制唱针上的跟随发声音高浮动指示球
            if (ballAlpha > 0f) {
                val ballY = pitchToY(smoothUserPitch)
                val ballRadius = 6.dp.toPx()

                val matchingNote = midiTimeline.find {
                    tCorrected >= it.startTimeMs && tCorrected < it.endTimeMs
                }
                val isMatching = matchingNote != null &&
                    kotlin.math.abs(
                        com.example.kore.midi.MidiScoreEngine.deviationFromSupportedOctavePoint(
                            userPitch = userPitch.toDouble(),
                            expectedPitch = matchingNote.pitch
                        )
                    ) <=
                    com.example.kore.midi.MidiScoreEngine.GOOD_TOLERANCE_SEMITONES

                val glowColor = if (isMatching) {
                    Color(0xFF34C759).copy(alpha = 0.4f * ballAlpha) // 唱准发绿光
                } else {
                    Color.White.copy(alpha = 0.2f * ballAlpha)
                }

                drawCircle(
                    color = glowColor,
                    radius = ballRadius * 2.2f,
                    center = androidx.compose.ui.geometry.Offset(lineX, ballY)
                )

                drawCircle(
                    color = Color.White.copy(alpha = ballAlpha),
                    radius = ballRadius,
                    center = androidx.compose.ui.geometry.Offset(lineX, ballY)
                )

                drawCircle(
                    color = if (isMatching) Color(0xFF34C759) else Color(0xFFFFCC00),
                    radius = ballRadius * 0.5f,
                    center = androidx.compose.ui.geometry.Offset(lineX, ballY)
                )
            }
        }

        // 右上角浮动的轻量级分数 & 完美度提示板
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
                .background(Color.Black.copy(alpha = 0.6f), shape = RoundedCornerShape(8.dp))
                .border(width = 1.dp, color = Color.White.copy(alpha = 0.1f), shape = RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "评分: $liveScore",
                color = Color(0xFFFFCC00),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            if (liveRating != null) {
                val ratingText = when (liveRating) {
                    com.example.kore.midi.ScoreState.PERFECT -> "PERFECT"
                    com.example.kore.midi.ScoreState.GOOD -> "GOOD"
                    com.example.kore.midi.ScoreState.MISS -> "MISS"
                }
                val ratingColor = when (liveRating) {
                    com.example.kore.midi.ScoreState.PERFECT -> Color(0xFFFF9500)
                    com.example.kore.midi.ScoreState.GOOD -> Color(0xFF34C759)
                    com.example.kore.midi.ScoreState.MISS -> Color(0xFFFF3B30)
                }
                Text(
                    text = ratingText,
                    color = ratingColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black
                )
            }
        }
    }
}

private fun midiToNoteName(midi: Int): String {
    if (midi <= 0) return "无"
    val notes = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    val octave = (midi / 12) - 1
    val noteIndex = midi % 12
    return "${notes[noteIndex]}$octave"
}

@Composable
fun RadarChart(
    pitch: Int,
    rhythm: Int,
    skill: Int,
    breath: Int,
    emotion: Int,
    overallScore: Float,
    modifier: Modifier = Modifier
) {
    androidx.compose.foundation.Canvas(modifier = modifier) {
        val centerX = size.width / 2f
        val centerY = size.height / 2f
        val maxRadius = size.width.coerceAtMost(size.height) / 2.3f

        val angles = DoubleArray(5) { i ->
            i * 2 * Math.PI / 5.0 - Math.PI / 2.0
        }

        // 1. Draw background concentric pentagons
        val steps = 4
        for (step in 1..steps) {
            val r = maxRadius * (step.toFloat() / steps)
            val path = androidx.compose.ui.graphics.Path()
            for (i in 0 until 5) {
                val x = centerX + r * Math.cos(angles[i]).toFloat()
                val y = centerY + r * Math.sin(angles[i]).toFloat()
                if (i == 0) {
                    path.moveTo(x, y)
                } else {
                    path.lineTo(x, y)
                }
            }
            path.close()
            drawPath(
                path = path,
                color = Color.White.copy(alpha = 0.08f),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx())
            )
        }

        // 2. Draw axis lines from center to vertices
        for (i in 0 until 5) {
            val x = centerX + maxRadius * Math.cos(angles[i]).toFloat()
            val y = centerY + maxRadius * Math.sin(angles[i]).toFloat()
            drawLine(
                color = Color.White.copy(alpha = 0.08f),
                start = androidx.compose.ui.geometry.Offset(centerX, centerY),
                end = androidx.compose.ui.geometry.Offset(x, y),
                strokeWidth = 1.dp.toPx()
            )
        }

        // 3. Draw user data polygon
        val values = floatArrayOf(
            pitch / 100f,
            rhythm / 100f,
            skill / 100f,
            breath / 100f,
            emotion / 100f
        )
        val dataPath = androidx.compose.ui.graphics.Path()
        val points = mutableListOf<androidx.compose.ui.geometry.Offset>()
        for (i in 0 until 5) {
            val r = maxRadius * values[i]
            val x = centerX + r * Math.cos(angles[i]).toFloat()
            val y = centerY + r * Math.sin(angles[i]).toFloat()
            points.add(androidx.compose.ui.geometry.Offset(x, y))
            if (i == 0) {
                dataPath.moveTo(x, y)
            } else {
                dataPath.lineTo(x, y)
            }
        }
        dataPath.close()

        // Fill user data with gold semi-transparent gradient
        drawPath(
            path = dataPath,
            color = Color(0xFFFF9500).copy(alpha = 0.35f)
        )
        // Stroke user data with thick gold line
        drawPath(
            path = dataPath,
            color = Color(0xFFFF9500),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx())
        )

        // Draw points
        points.forEach { pt ->
            drawCircle(
                color = Color.White,
                radius = 3.dp.toPx(),
                center = pt
            )
            drawCircle(
                color = Color(0xFFFF9500),
                radius = 1.5.dp.toPx(),
                center = pt
            )
        }
    }
}
