package com.example.kore

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
        enableEdgeToEdge()
        setContent {
            KoreTheme {
                Scaffold(
                    modifier = Modifier.fillMaxSize()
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
    val userName = remember { mutableStateOf(prefs.getString("user_name", "张大爷") ?: "张大爷") }
    val demoVideoUriStr = remember { mutableStateOf(prefs.getString("demo_video_uri", "") ?: "") }
    val backingVideoUriStr = remember { mutableStateOf(prefs.getString("backing_video_uri", "") ?: "") }


    val demoVideoUri = remember {
        mutableStateOf(if (demoVideoUriStr.value.isNotEmpty()) Uri.parse(demoVideoUriStr.value) else null)
    }
    val backingVideoUri = remember {
        mutableStateOf(if (backingVideoUriStr.value.isNotEmpty()) Uri.parse(backingVideoUriStr.value) else null)
    }

    // Main Interactive States
    val songTitle = remember { mutableStateOf("最亲爱的人") }
    val isAccompanimentMode = remember { mutableStateOf(false) } // False = Demo/范唱, True = Accompaniment/伴奏
    val isRecording = remember { mutableStateOf(false) }
    val showPlayerControls = remember { mutableStateOf(true) } // Controls visible or hidden
    val currentAmplitude = remember { mutableFloatStateOf(0f) }

    // Dialog Toggle States
    val showSongSelectorDialog = remember { mutableStateOf(false) }
    val showShareDialog = remember { mutableStateOf(false) }
    val showCalibrationDialog = remember { mutableStateOf(false) }
    val isCalibrating = remember { mutableStateOf(false) }
    val calibrationResult = remember { mutableStateOf<Int?>(null) }
    val calibrationError = remember { mutableStateOf<String?>(null) }
    val showSettingsDialog = remember { mutableStateOf(false) }
    val showWorksManager = remember { mutableStateOf(false) }

    // ExoPlayer States
    val isPlaying = remember { mutableStateOf(false) }
    val playbackState = remember { mutableIntStateOf(Player.STATE_IDLE) }
    val currentPosition = remember { mutableLongStateOf(0L) }
    val duration = remember { mutableLongStateOf(0L) }

    // Saved audio file descriptors
    val lastSavedFilePath = remember { mutableStateOf("") }
    val lastSavedFileName = remember { mutableStateOf("") }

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

    // File Pickers (Invoked inside the "选歌" Dialog)
    val demoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            demoVideoUri.value = uri
            prefs.edit().putString("demo_video_uri", uri.toString()).apply()
            Toast.makeText(context, "范唱视频导入成功", Toast.LENGTH_SHORT).show()
        }
    }

    val backingPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            backingVideoUri.value = uri
            prefs.edit().putString("backing_video_uri", uri.toString()).apply()
            Toast.makeText(context, "伴奏视频导入成功", Toast.LENGTH_SHORT).show()
        }
    }

    // Listen to video progress transitions & STATE_ENDED auto-stop
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying.value = playing
            }

            override fun onPlaybackStateChanged(state: Int) {
                playbackState.intValue = state
                if (state == Player.STATE_READY) {
                    duration.longValue = exoPlayer.duration.coerceAtLeast(0L)
                } else if (state == Player.STATE_ENDED) {
                    // Situation B: Auto-stop and save when playback reaches end
                    if (isRecording.value) {
                        isRecording.value = false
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
                                showShareDialog.value = true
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

    // Slide progress bar update loop
    LaunchedEffect(isPlaying.value) {
        if (isPlaying.value) {
            while (isPlaying.value) {
                currentPosition.longValue = exoPlayer.currentPosition
                delay(150)
            }
        }
    }

    // Media file loading matching mode switch (Seamless with position retention)
    LaunchedEffect(isAccompanimentMode.value, demoVideoUri.value, backingVideoUri.value) {
        val currentPos = exoPlayer.currentPosition
        val wasPlaying = exoPlayer.isPlaying

        exoPlayer.clearMediaItems()
        val targetUri = if (isAccompanimentMode.value) backingVideoUri.value else demoVideoUri.value
        if (targetUri != null) {
            exoPlayer.setMediaItem(MediaItem.fromUri(targetUri))
            exoPlayer.prepare()
            if (currentPos > 0L) {
                exoPlayer.seekTo(currentPos)
            }
            if (wasPlaying || isRecording.value) {
                exoPlayer.play()
            } else {
                exoPlayer.pause()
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
        showPlayerControls.value = false

        // Force player to 0 and begin playback
        exoPlayer.seekTo(0)
        exoPlayer.play()

        // Kick off AudioRecord standard recorder
        startAudioRecording(
            context = context,
            tempFile = activeTempFile,
            isRecordingState = isRecording,
            currentAmplitude = currentAmplitude
        )
    }

    // Stop Recording helper
    fun stopRecordingFlow() {
        if (!isRecording.value) return
        isRecording.value = false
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
                showShareDialog.value = true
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
        activeRecordJob?.cancel()
        activeRecordJob = null
        
        currentAmplitude.value = 0f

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
            songTitle = songTitle,
            demoVideoUri = demoVideoUri,
            backingVideoUri = backingVideoUri,
            demoPickerLauncher = demoPickerLauncher,
            backingPickerLauncher = backingPickerLauncher,
            showCalibrationDialog = showCalibrationDialog,
            isCalibrating = isCalibrating,
            calibrationResult = calibrationResult,
            calibrationError = calibrationError,
            coroutineScope = coroutineScope,
            modifier = modifier,
            onBack = { showSettingsDialog.value = false },
            onNavigateToWorks = { showWorksManager.value = true }
        )
    } else {
        // Full Screen Container with WeSing Solid Dark background
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color(0xFF121214))
        ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            // 1. Core Video / Sheet music scroll area (fills remaining top height)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clickable {
                        // Clicking anywhere on the video area toggles Play/Pause naturally
                        val targetUri = if (isAccompanimentMode.value) backingVideoUri.value else demoVideoUri.value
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
                val activeUri = if (isAccompanimentMode.value) backingVideoUri.value else demoVideoUri.value
                if (activeUri != null) {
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
                            "请点击下方的 [选歌] 按钮来导入本地简谱 MP4",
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
                                val targetUri = if (isAccompanimentMode.value) backingVideoUri.value else demoVideoUri.value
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

                        // SeekBar occupying the rest of the horizontal space
                        Slider(
                            value = currentPosition.longValue.toFloat(),
                            onValueChange = { newValue ->
                                currentPosition.longValue = newValue.toLong()
                                exoPlayer.seekTo(newValue.toLong())
                            },
                            valueRange = 0f..duration.longValue.toFloat().coerceAtLeast(1f),
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color.White,
                                inactiveTrackColor = Color.Gray.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 3. WeSing Classic 5-Button Console + Centered Playback duration below (locked to bottom, height 160dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp)
                    .background(Color(0xFF0F0F12))
                    .padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // Horizontal Layout of Five buttons
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    // Button 1: 原唱 (Original vocal toggle)
                    val originalActive = !isAccompanimentMode.value
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clickable {
                                isAccompanimentMode.value = !isAccompanimentMode.value
                            }
                            .padding(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = "原唱开关",
                            tint = if (originalActive) Color.White else Color(0xFF8E8E93),
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "原唱",
                            color = if (originalActive) Color.White else Color(0xFF8E8E93),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // Button 2: 选歌 (Folder select)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clickable {
                                showSongSelectorDialog.value = true
                            }
                            .padding(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = "选歌",
                            tint = Color(0xFF8E8E93),
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "选歌",
                            color = Color(0xFF8E8E93),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // Button 3 (Center): 麦克风录音键 (Large circular record control)
                    val micScale = if (isRecording.value) {
                        1f + currentAmplitude.floatValue * 0.35f
                    } else {
                        1f
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(64.dp)
                                .scale(micScale)
                                .border(
                                    width = 3.dp,
                                    color = if (isRecording.value) Color.Red.copy(alpha = breathingAlpha) else Color.Transparent,
                                    shape = CircleShape
                                )
                                .clip(CircleShape)
                                .background(Color.Red)
                                .clickable {
                                    if (isRecording.value) {
                                        stopRecordingFlow()
                                    } else {
                                        startRecordingFlow()
                                    }
                                }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = "录音开关",
                                tint = Color.White,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (isRecording.value) "暂停" else "开始录音",
                            color = Color(0xFFFF4D4D),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // Button 4: 重录 (Reset current session)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clickable {
                                if (isRecording.value) {
                                    reRecordFlow()
                                } else {
                                    Toast.makeText(context, "请先点击红色按钮开始录音", Toast.LENGTH_SHORT).show()
                                }
                            }
                            .padding(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "重录",
                            tint = if (isRecording.value) Color.White else Color(0x33FFFFFF),
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "重录",
                            color = if (isRecording.value) Color.White else Color(0x33FFFFFF),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // Button 5: 完成 (Save and popup dialog)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clickable {
                                if (isRecording.value) {
                                    stopRecordingFlow()
                                } else {
                                    // If already recorded but inactive
                                    if (lastSavedFilePath.value.isNotEmpty()) {
                                        showShareDialog.value = true
                                    } else {
                                        Toast.makeText(context, "请录音完成后再点击完成", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                            .padding(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "完成",
                            tint = if (isRecording.value || lastSavedFilePath.value.isNotEmpty()) Color.Green else Color(0x33FFFFFF),
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "完成",
                            color = if (isRecording.value || lastSavedFilePath.value.isNotEmpty()) Color.White else Color(0x33FFFFFF),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // Centered Duration label at the absolute bottom
                Text(
                    text = "${formatTime(currentPosition.longValue)} / ${formatTime(duration.longValue)}",
                    color = Color(0x99FFFFFF),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 2.dp)
                )
            }
        }

        // 4. Top-Left Floating Overlay: "歌手: 张大爷 | 正在演唱: 《最亲爱的人》"
        Box(
            modifier = Modifier
                .padding(16.dp)
                .background(Color.Black.copy(alpha = 0.67f), shape = RoundedCornerShape(4.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(
                text = "歌手: ${userName.value} | 正在演唱: 《${songTitle.value}》",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }

        // 5. Top-Right Floating Overlay: Settings Gear Icon
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(16.dp)
        ) {
            IconButton(
                onClick = { showSettingsDialog.value = true },
                modifier = Modifier
                    .size(36.dp)
                    .background(Color.Black.copy(alpha = 0.67f), shape = CircleShape)
            ) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = "设置",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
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

                    // Song input
                    OutlinedTextField(
                        value = songTitle.value,
                        onValueChange = { songTitle.value = it },
                        label = { Text("歌名") },
                        leadingIcon = { Icon(Icons.Default.MusicNote, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // File Import options
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { demoPickerLauncher.launch("video/mp4") },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
                        ) {
                            Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("导入本地范唱 (.mp4)", fontSize = 13.sp)
                        }

                        Button(
                            onClick = { backingPickerLauncher.launch("video/mp4") },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
                        ) {
                            Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("导入本地伴奏 (.mp4)", fontSize = 13.sp)
                        }

                        OutlinedButton(
                            onClick = {
                                val demoOnline = Uri.parse("https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4")
                                val backingOnline = Uri.parse("https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/ElephantsDream.mp4")
                                demoVideoUri.value = demoOnline
                                backingVideoUri.value = backingOnline
                                prefs.edit().putString("demo_video_uri", demoOnline.toString()).apply()
                                prefs.edit().putString("backing_video_uri", backingOnline.toString()).apply()
                                songTitle.value = "测试在线流"
                                Toast.makeText(context, "已载入内置测试在线视频流", Toast.LENGTH_SHORT).show()
                                showSongSelectorDialog.value = false
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("加载内置测试在线流", fontSize = 13.sp)
                        }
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
                        "歌唱干声录制完成",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF2E7D32)
                    )

                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = Color(0xFF4CAF50),
                        modifier = Modifier.size(54.dp)
                    )

                    Text(
                        text = "恭喜您唱完！您的纯人声干声已成功保存到手机本地存储：",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )

                    // Safe local path box
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(8.dp)
                            )
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "保存文件名：",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = lastSavedFileName.value,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "保存路径：",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = lastSavedFilePath.value,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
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
                        modifier = Modifier.fillMaxWidth(),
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
                            modifier = Modifier.weight(1.5f),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
                        ) {
                            Icon(
                                imageVector = if (isPreviewPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (isPreviewPlaying) "暂停试听" else "播放试听", fontSize = 12.sp)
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
                                        context.startActivity(Intent.createChooser(shareIntent, "发送干声文件给老师"))
                                    } catch (e: Exception) {
                                        Toast.makeText(context, "分享失败: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    Toast.makeText(context, "文件不存在", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.weight(2f),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("分享给老师 (微信/QQ)", fontSize = 12.sp)
                        }
                    }

                    TextButton(
                        onClick = {
                            previewPlayer.value?.release()
                            previewPlayer.value = null
                            isPreviewPlaying = false
                            showShareDialog.value = false
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("关闭窗口", color = MaterialTheme.colorScheme.outline)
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

    }

// Background AudioRecorder instance references to handle background state safely
private var activeAudioRecord: AudioRecord? = null
private var activeRecordJob: Job? = null

/**
 * Starts audio recording on a background Dispatcher.IO thread.
 */
private fun startAudioRecording(
    context: Context,
    tempFile: File,
    isRecordingState: MutableState<Boolean>,
    currentAmplitude: MutableState<Float>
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

        activeRecordJob = CoroutineScope(Dispatchers.IO).launch {
            val buffer = ByteArray(bufferSize)
            try {
                tempFile.outputStream().use { fos ->
                    while (isRecordingState.value) {
                        val readBytes = recordInstance.read(buffer, 0, buffer.size)
                        if (readBytes > 0) {
                            fos.write(buffer, 0, readBytes)

                            // Real-time amplitude calculation for visual animations (16-bit PCM Mono)
                            var maxAmp = 0
                            for (i in 0 until readBytes step 2) {
                                if (i + 1 < readBytes) {
                                    val sample = (buffer[i + 1].toInt() shl 8) or (buffer[i].toInt() and 0xff)
                                    val absSample = kotlin.math.abs(sample)
                                    if (absSample > maxAmp) {
                                        maxAmp = absSample
                                    }
                                }
                            }
                            // Smoothly assign max amplitude
                            currentAmplitude.value = (maxAmp.toFloat() / Short.MAX_VALUE.toFloat()).coerceIn(0f, 1f)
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
    onSaveComplete: (File, String) -> Unit
) {
    // Release recorder
    try {
        activeAudioRecord?.stop()
        activeAudioRecord?.release()
        activeAudioRecord = null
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

    val songNameClean = sanitizeFileName(song.ifEmpty { "最亲爱的人" })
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
        outFile.outputStream().use { out ->
            writeWavHeader(out, 1, sampleRate, 16, remainingDataLength)
            tempRawFile.inputStream().use { input ->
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
        outFile.outputStream().use { out ->
            writeWavHeader(out, 1, sampleRate, 16, remainingDataLength)
            tempRawFile.inputStream().use { input ->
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
        outStream = outFile.outputStream()
    }

    val bufferInfo = MediaCodec.BufferInfo()
    val pcmInput = tempRawFile.inputStream()
    if (alignedSkipBytes > 0) {
        pcmInput.skip(alignedSkipBytes.toLong())
    }

    val inputBuffer = ByteArray(4096)
    var isPcmEof = false
    var isEncoderEof = false

    try {
        while (!isEncoderEof) {
            if (!isPcmEof) {
                val inputIndex = codec.dequeueInputBuffer(10000)
                if (inputIndex >= 0) {
                    val codecBuffer = codec.getInputBuffer(inputIndex)
                    if (codecBuffer != null) {
                        codecBuffer.clear()
                        val bytesRead = pcmInput.read(inputBuffer)
                        if (bytesRead <= 0) {
                            isPcmEof = true
                            codec.queueInputBuffer(
                                inputIndex, 0, 0, 0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                        } else {
                            codecBuffer.put(inputBuffer, 0, bytesRead)
                            codec.queueInputBuffer(
                                inputIndex, 0, bytesRead, 0L, 0
                            )
                        }
                    }
                }
            }

            val outputIndex = codec.dequeueOutputBuffer(bufferInfo, 10000)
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
            } else if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (useMuxer) {
                    val newFormat = codec.outputFormat
                    trackIndex = muxer!!.addTrack(newFormat)
                    muxer.start()
                    muxerStarted = true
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

/**
 * Prepares milliseconds duration strings.
 */
private fun formatTime(ms: Long): String {
    val totalSeconds = (ms / 1000).toInt()
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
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
    val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
    var hasWired = false
    var hasBluetooth = false

    for (device in devices) {
        when (device.type) {
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET -> {
                hasWired = true
            }
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> {
                hasBluetooth = true
            }
        }
    }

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
        hasWired -> (hardwareBufferLatencyMs + 15).coerceIn(35, 80) // 有线耳机典型值 40-55ms
        hasBluetooth -> 220 // 蓝牙音频协议栈缓存无法预测且波动大，默认使用 220ms 安全估算
        else -> (hardwareBufferLatencyMs + 25).coerceIn(50, 110) // 扬声器外放典型值 65-85ms
    }
}

@Composable
fun SettingsScreen(
    context: Context,
    prefs: android.content.SharedPreferences,
    songTitle: MutableState<String>,
    demoVideoUri: MutableState<Uri?>,
    backingVideoUri: MutableState<Uri?>,
    demoPickerLauncher: androidx.activity.result.ActivityResultLauncher<String>,
    backingPickerLauncher: androidx.activity.result.ActivityResultLauncher<String>,
    showCalibrationDialog: MutableState<Boolean>,
    isCalibrating: MutableState<Boolean>,
    calibrationResult: MutableState<Int?>,
    calibrationError: MutableState<String?>,
    coroutineScope: CoroutineScope,
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
    onNavigateToWorks: () -> Unit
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
            // Works Management Entrance Card
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1C1C1E)),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onNavigateToWorks() }
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Folder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Column {
                            Text(
                                text = "作品管理",
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "管理、试听与分享您的录音作品",
                                color = Color.Gray,
                                fontSize = 11.sp
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.Default.ArrowForward,
                        contentDescription = null,
                        tint = Color.Gray,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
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
                    val customLatency = AudioCalibrator.getCalibratedLatency(context)
                    val currentEstimate = estimateAudioLatency(context)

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

            // Section 2: 伴奏与资源导入
            Text(
                text = "伴奏与资源导入",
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
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { demoPickerLauncher.launch("video/mp4") },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2C2C2E))
                    ) {
                        Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("导入本地范唱 (.mp4)", fontSize = 13.sp, color = Color.White)
                    }

                    Button(
                        onClick = { backingPickerLauncher.launch("video/mp4") },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2C2C2E))
                    ) {
                        Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("导入本地伴奏 (.mp4)", fontSize = 13.sp, color = Color.White)
                    }

                    OutlinedButton(
                        onClick = {
                            val demoOnline = Uri.parse("https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4")
                            val backingOnline = Uri.parse("https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/ElephantsDream.mp4")
                            demoVideoUri.value = demoOnline
                            backingVideoUri.value = backingOnline
                            prefs.edit().putString("demo_video_uri", demoOnline.toString()).apply()
                            prefs.edit().putString("backing_video_uri", backingOnline.toString()).apply()
                            songTitle.value = "测试在线流"
                            Toast.makeText(context, "已载入内置测试在线视频流", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                    ) {
                        Text("加载内置测试在线流", fontSize = 13.sp)
                    }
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
            val sdf = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
            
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
                                        text = "$dateStr • ${String.format(Locale.getDefault(), "%.2f MB", fileSizeMb)}",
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
