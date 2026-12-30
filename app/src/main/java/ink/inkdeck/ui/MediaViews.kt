package ink.inkdeck.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ink.inkdeck.R
import ink.inkdeck.data.AnkiRepository
import ink.inkdeck.data.LatexSupport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

/**
 * 卡片里的媒体：图片直接解码 collection.media 里的文件，音频用 MediaPlayer 播放。
 * 缺文件时显示「（缺图/缺音频：名字）」，不静默留白。
 */
@Composable
internal fun MediaImage(
    repository: AnkiRepository,
    name: String,
    latexSources: Map<String, String> = emptyMap(),
) {
    val isLatex = LatexSupport.isLatexImage(name)
    // 公式图片可能是 .png 或 .svg：ExtractLatex 只给出其中一种名字，这里兼容另一扩展名。
    val file = remember(name) {
        repository.mediaFile(name) ?: if (isLatex) {
            LatexSupport.alternateName(name)?.let { repository.mediaFile(it) }
        } else {
            null
        }
    }
    if (file == null) {
        if (isLatex) {
            LatexFallback(name, latexSources)
        } else {
            InkText(text = stringResource(R.string.media_missing_image, name), size = 16.sp)
        }
        return
    }
    // T039：当前解码器（BitmapFactory）只能解码位图。Anki 的 SVG 公式图保留源码降级，
    // 不误报「缺图 / 无法解码」；本地 JLaTeXMath 渲染在后续任务中处理。
    if (isLatex && LatexSupport.isSvg(file.name)) {
        LatexFallback(name, latexSources)
        return
    }
    val identity = "${file.absolutePath}|${file.lastModified()}|${file.length()}"
    val imageState by produceState<ImageLoadState>(initialValue = ImageLoadState.Loading, identity) {
        value = withContext(Dispatchers.IO) {
            val cached = ImageCache.get(identity)
            if (cached != null) return@withContext ImageLoadState.Ready(cached)
            val decoded = decodeSampled(file)
            if (decoded == null) {
                ImageLoadState.Failed
            } else {
                ImageCache.put(identity, decoded)
                ImageLoadState.Ready(decoded)
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    when (val state = imageState) {
        ImageLoadState.Loading -> InkText(
            text = stringResource(R.string.media_loading_image, name),
            size = 16.sp,
        )
        ImageLoadState.Failed -> InkText(
            text = stringResource(R.string.media_undecodable_image, name),
            size = 16.sp,
        )
        is ImageLoadState.Ready -> Image(
            bitmap = state.bitmap.asImageBitmap(),
            contentDescription = name,
            modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
            contentScale = ContentScale.Fit,
        )
    }
}

private sealed interface ImageLoadState {
    data object Loading : ImageLoadState
    data class Ready(val bitmap: Bitmap) : ImageLoadState
    data object Failed : ImageLoadState
}

/** 按文件身份缓存解码结果，上限 8MB，避免同一卡片反复解码或低内存设备无限堆积。 */
private object ImageCache {
    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun get(key: String): Bitmap? = cache.get(key)

    fun put(key: String, value: Bitmap) {
        cache.put(key, value)
    }
}

/**
 * 公式图片缺失（或 SVG 暂不能解码）时的降级：等宽显示公式源码 + 标注「公式未渲染」。
 * 绝不显示「缺图」，避免用户误以为牌组本身坏了。
 */
@Composable
private fun LatexFallback(name: String, latexSources: Map<String, String>) {
    val source = LatexSupport.formulaFor(name, latexSources)
    val ink = LocalInkColors.current.ink
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        if (!source.isNullOrBlank()) {
            BasicText(
                text = source,
                style = TextStyle(
                    color = ink,
                    fontSize = LocalInkBodySize.current,
                    fontWeight = FontWeight.Normal,
                    fontFamily = FontFamily.Monospace,
                ),
            )
            Spacer(Modifier.height(2.dp))
        }
        InkText(text = stringResource(R.string.latex_unrendered), size = 14.sp)
    }
}

/**
 * 按最长边采样解码。卡片里经常有手机拍的几千万像素照片，原尺寸解码在低内存
 * 墨水屏设备上很容易 OOM；这里先读尺寸，再按 2 的幂降采样。
 */
private fun decodeSampled(file: File, maxDimension: Int = 2048): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    var longest = max(bounds.outWidth, bounds.outHeight)
    while (longest / sample > maxDimension) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeFile(file.absolutePath, options)
}

@Composable
internal fun SoundButton(repository: AnkiRepository, name: String) {
    val context = LocalContext.current
    val file = remember(name) { repository.mediaFile(name) }
    if (file == null) {
        InkText(text = stringResource(R.string.media_missing_audio, name), size = 16.sp)
        return
    }
    val ink = LocalInkColors.current.ink
    val interaction = remember {
        androidx.compose.foundation.interaction.MutableInteractionSource()
    }
    Spacer(Modifier.height(4.dp))
    // 和 AnkiDroid 一样只给一个播放按钮：48dp 方块 + ▶，不写文件名。
    Box(
        modifier = Modifier
            .size(48.dp)
            .border(width = 2.dp, color = ink)
            .clickable(interactionSource = interaction, indication = null) {
                SoundPlayer.play(context, file)
            },
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.text.BasicText(
            text = "▶",
            style = androidx.compose.ui.text.TextStyle(color = ink, fontSize = 18.sp),
        )
    }
}

/** 有 `[sound:]` 时显示的 ≥48dp 重播入口；按卡片内顺序重播全部音频。 */
@Composable
internal fun AudioReplayBar(repository: AnkiRepository, names: List<String>) {
    val context = LocalContext.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(4.dp))
        InkOutlineButton(
            label = stringResource(R.string.audio_replay),
            onClick = { playSounds(context, repository, names) },
            textSize = 16.sp,
            modifier = Modifier.heightIn(min = inkDp(48.dp)),
        )
        AudioPlaybackStatus()
        Spacer(Modifier.height(4.dp))
    }
}

/** 播放失败的静态文案（没有 Spinner/Toast 动画）；成功播放时不占空间。 */
@Composable
internal fun AudioPlaybackStatus() {
    if (SoundPlayer.state == AudioPlaybackState.FAILED) {
        val name = SoundPlayer.failedName
        if (!name.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            InkText(text = stringResource(R.string.audio_play_failed, name), size = 14.sp)
        }
    }
}

/** 解析文件名→媒体文件：缺失的名字记下来，其余按顺序交给单播放器队列。 */
internal fun playSounds(context: Context, repository: AnkiRepository, names: List<String>) {
    val files = mutableListOf<File>()
    var missing: String? = null
    names.forEach { name ->
        val file = repository.mediaFile(name)
        if (file != null) {
            files += file
        } else if (missing == null) {
            missing = name
        }
    }
    SoundPlayer.playSequence(context, files, missing)
}

enum class AudioPlaybackState { IDLE, PLAYING, FAILED }

/**
 * 全局只保留一个播放器：卡片里常有多段 [sound:]，连续点两个时不能叠在一起响。
 * [playSequence] 按顺序播放整张卡片一侧的全部音频；同时在整段播放期间只持有一个
 * 短暂音频焦点，最后一段结束 / 被替换 / 离开卡片时释放。
 */
internal object SoundPlayer {
    private var player: MediaPlayer? = null
    private var focusRequest: AudioFocusRequest? = null
    private var audioManager: AudioManager? = null
    private var attributes: AudioAttributes? = null
    private var queue: List<File> = emptyList()
    private var index = 0
    private var pendingMissing: String? = null
    private var token = 0

    var state by mutableStateOf(AudioPlaybackState.IDLE)
        private set
    var failedName by mutableStateOf<String?>(null)
        private set

    fun play(context: Context, file: File) = playSequence(context, listOf(file))

    fun playSequence(context: Context, files: List<File>, missingName: String? = null) {
        releaseAll()
        failedName = null
        pendingMissing = missingName
        if (files.isEmpty()) {
            if (missingName != null) {
                failedName = missingName
                state = AudioPlaybackState.FAILED
            } else {
                state = AudioPlaybackState.IDLE
            }
            return
        }
        Log.i(LOG_TAG, "play sequence count=${files.size} missing=${missingName.orEmpty()}")
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val manager = context.getSystemService(AudioManager::class.java)
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(audioAttributes)
            .build()
        if (manager != null &&
            manager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        ) {
            failedName = files.first().name
            state = AudioPlaybackState.FAILED
            return
        }
        audioManager = manager
        focusRequest = focus
        attributes = audioAttributes
        queue = files
        index = 0
        state = AudioPlaybackState.PLAYING
        playCurrent()
    }

    private fun playCurrent() {
        if (index >= queue.size) {
            finishSequence()
            return
        }
        val file = queue[index]
        val myToken = ++token
        val next = MediaPlayer()
        try {
            next.setAudioAttributes(attributes)
            next.setDataSource(file.absolutePath)
            next.setOnPreparedListener { mp ->
                if (myToken != token || player !== mp) {
                    runCatching { mp.release() }
                    return@setOnPreparedListener
                }
                try {
                    mp.start()
                } catch (_: Exception) {
                    fail(file.name)
                }
            }
            next.setOnCompletionListener {
                Handler(Looper.getMainLooper()).post {
                    if (myToken != token) return@post
                    runCatching { next.release() }
                    if (player === next) player = null
                    index += 1
                    playCurrent()
                }
            }
            next.setOnErrorListener { _, _, _ ->
                Handler(Looper.getMainLooper()).post {
                    if (myToken == token) fail(file.name)
                }
                true
            }
            player = next
            next.prepareAsync()
        } catch (_: Exception) {
            runCatching { next.release() }
            fail(file.name)
        }
    }

    private fun finishSequence() {
        val missing = pendingMissing
        releaseAll()
        if (missing != null) {
            failedName = missing
            state = AudioPlaybackState.FAILED
        } else {
            state = AudioPlaybackState.IDLE
        }
    }

    private fun fail(name: String) {
        Log.w(LOG_TAG, "play failed: $name")
        releaseAll()
        failedName = name
        state = AudioPlaybackState.FAILED
    }

    /** 外部停止（离开卡片/切换页面）：释放播放器与音频焦点，清掉失败文案。 */
    fun stop() {
        if (state == AudioPlaybackState.PLAYING) Log.i(LOG_TAG, "stop")
        releaseAll()
        failedName = null
        state = AudioPlaybackState.IDLE
    }

    private fun releaseAll() {
        token++
        player?.let { current ->
            runCatching { if (current.isPlaying) current.stop() }
            runCatching { current.release() }
        }
        player = null
        focusRequest?.let { request -> runCatching { audioManager?.abandonAudioFocusRequest(request) } }
        focusRequest = null
        audioManager = null
        attributes = null
        queue = emptyList()
        index = 0
        pendingMissing = null
    }

    private const val LOG_TAG = "SoundPlayer"
}
