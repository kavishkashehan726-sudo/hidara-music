package com.nimaa.hidara.ui.player

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.nimaa.hidara.R
import com.nimaa.hidara.data.Prefs
import com.nimaa.hidara.data.lyrics.Lyrics
import com.nimaa.hidara.data.lyrics.LyricsTranslator
import com.nimaa.hidara.data.model.Song
import com.nimaa.hidara.graph
import com.nimaa.hidara.ui.components.GroupRow
import com.nimaa.hidara.ui.components.GroupedSection
import com.nimaa.hidara.ui.components.IosSwitch
import com.nimaa.hidara.ui.components.SheetGrabber
import com.nimaa.hidara.ui.theme.hidara
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Languages lyrics can be translated into, as on desktop: code to name. */
val LyricLanguages = listOf(
    "en" to "English", "si" to "Sinhala", "ta" to "Tamil", "hi" to "Hindi", "es" to "Spanish",
    "fr" to "French", "de" to "German", "ja" to "Japanese", "ko" to "Korean", "pt" to "Portuguese",
    "ru" to "Russian", "ar" to "Arabic", "zh-CN" to "Chinese",
)

/** The language translations go into: the chosen one, else the phone's own (when it's on the list), else English. */
fun translateTarget(prefs: Prefs): String {
    if (prefs.lyricsTranslateTo.isNotBlank()) return prefs.lyricsTranslateTo
    val phone = Locale.getDefault().language
    return LyricLanguages.firstOrNull { it.first.substringBefore('-') == phone }?.first ?: "en"
}

/** The lyrics' text, line by line, in the same order the panel numbers them. */
fun lyricLines(lyrics: Lyrics?): List<String> = when (lyrics) {
    is Lyrics.Synced -> lyrics.lines.map { it.text }
    is Lyrics.Plain -> lyrics.text.lines()
    else -> emptyList()
}

/**
 * What goes under each line: the romanisation and the translation, each when it's
 * turned on and has something to say. The translation is left out when the song is
 * already in the language asked for.
 */
suspend fun lyricExtras(context: Context, song: Song, lyrics: Lyrics?, prefs: Prefs): List<String?> {
    val lines = lyricLines(lyrics)
    if (lines.isEmpty() || (!prefs.lyricsTranslate && !prefs.lyricsRomanise)) return emptyList()
    val to = translateTarget(prefs)
    val found = runCatching { context.graph.lyricsTranslator.of("${song.id}:${lyrics?.source}", lines, to) }.getOrElse {
        android.util.Log.w("hidara", "Lyrics translation failed", it)
        // Offline: romanising still works on the phone itself
        LyricsTranslator.Extras(lines.map { null }, lines.map { if (LyricsTranslator.needsRomanising(it)) LyricsTranslator.offline(it) else null }, null)
    }
    val alreadyThere = found.from?.substringBefore('-') == to.substringBefore('-')
    return lines.indices.map { i ->
        listOfNotNull(
            found.romanised[i].takeIf { prefs.lyricsRomanise },
            found.translated[i].takeIf { prefs.lyricsTranslate && !alreadyThere },
        ).joinToString("\n").ifBlank { null }
    }
}

/** Translate, romanise, share: the lyrics' own options, from the button over them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LyricsOptionsSheet(onShare: () -> Unit, onDismiss: () -> Unit) {
    val graph = LocalContext.current.graph
    val prefs by graph.settings.prefs.collectAsState()
    var picking by remember { mutableStateOf(false) }
    val to = translateTarget(prefs)
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = hidara.bg0, dragHandle = { SheetGrabber() }) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(
                stringResource(R.string.lyrics_options), style = MaterialTheme.typography.titleLarge, color = hidara.fg0,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
            )
            GroupedSection {
                GroupRow(
                    stringResource(R.string.lyrics_translate), icon = R.drawable.ph_translate_fill, iconColor = Color(0xFF0A84FF),
                    subtitle = stringResource(R.string.lyrics_translate_body),
                ) { IosSwitch(prefs.lyricsTranslate, { v -> graph.settings.update { copy(lyricsTranslate = v) } }) }
                GroupRow(
                    stringResource(R.string.lyrics_translate_into), icon = R.drawable.ph_translate, iconColor = Color(0xFF30B0C7),
                    value = LyricLanguages.firstOrNull { it.first == to }?.second ?: to, chevron = true,
                    onClick = { picking = !picking },
                )
                if (picking) {
                    LyricLanguages.forEach { (code, name) ->
                        GroupRow(
                            name, value = if (code == to) "✓" else null,
                            onClick = {
                                graph.settings.update { copy(lyricsTranslateTo = code, lyricsTranslate = true) }
                                picking = false
                            },
                        )
                    }
                }
                GroupRow(
                    stringResource(R.string.lyrics_romanise), icon = R.drawable.ph_quotes_fill, iconColor = Color(0xFFFF9F0A),
                    subtitle = stringResource(R.string.lyrics_romanise_body),
                ) { IosSwitch(prefs.lyricsRomanise, { v -> graph.settings.update { copy(lyricsRomanise = v) } }) }
                GroupRow(
                    stringResource(R.string.lyrics_share), icon = R.drawable.ph_share_network_fill, iconColor = Color(0xFFFF375F),
                    subtitle = stringResource(R.string.lyrics_share_body), chevron = true, divider = false,
                    onClick = onShare,
                )
            }
        }
    }
}

/**
 * Pick up to four lines and share them as a picture: the cover's colours, the lines
 * big, the song under them. Opens with [start] picked.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LyricShareSheet(song: Song, lyrics: Lyrics?, extras: List<String?>, start: Int, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lines = remember(lyrics) { lyricLines(lyrics) }
    var picked by remember(start) { mutableStateOf(if (start in lines.indices && lines[start].isNotBlank()) setOf(start) else emptySet()) }
    var withExtras by remember { mutableStateOf(true) }
    var card by remember { mutableStateOf<Bitmap?>(null) }
    val hasExtras = picked.any { extras.getOrNull(it) != null }
    LaunchedEffect(picked, withExtras) {
        card = if (picked.isEmpty()) null else LyricCard.render(
            context, song,
            picked.sorted().map { lines[it] to extras.getOrNull(it).takeIf { withExtras } },
        )
    }
    val state = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = hidara.bg0, dragHandle = { SheetGrabber() }) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
            Text(
                stringResource(R.string.lyrics_share), style = MaterialTheme.typography.titleLarge, color = hidara.fg0,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            )
            Text(
                stringResource(R.string.lyrics_share_pick), style = MaterialTheme.typography.bodySmall, color = hidara.fg2,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            )
            Box(Modifier.fillMaxWidth().height(230.dp), contentAlignment = Alignment.Center) {
                card?.let {
                    Image(it.asImageBitmap(), null, Modifier.height(230.dp).aspectRatio(4f / 5f).clip(RoundedCornerShape(14.dp)))
                }
            }
            Spacer(Modifier.height(12.dp))
            val list = rememberLazyListState(initialFirstVisibleItemIndex = start.coerceIn(0, (lines.size - 1).coerceAtLeast(0)))
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp), state = list) {
                itemsIndexed(lines) { i, line ->
                    if (line.isBlank()) return@itemsIndexed
                    val on = i in picked
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                picked = when {
                                    on -> picked - i
                                    picked.size >= MAX_LINES -> picked
                                    else -> picked + i
                                }
                            }
                            .padding(horizontal = 24.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(20.dp).clip(CircleShape).background(if (on) hidara.accent else hidara.bg2),
                            contentAlignment = Alignment.Center,
                        ) { if (on) Icon(painterResource(R.drawable.ph_check_fill), null, tint = Color.White, modifier = Modifier.size(12.dp)) }
                        Text(
                            line, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight(if (on) 700 else 500)),
                            color = if (on) hidara.fg0 else hidara.fg1, modifier = Modifier.padding(start = 14.dp),
                        )
                    }
                }
            }
            if (hasExtras) {
                GroupedSection(Modifier.padding(top = 8.dp)) {
                    GroupRow(stringResource(R.string.lyrics_share_extras), divider = false) { IosSwitch(withExtras, { withExtras = it }) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 14.dp, start = 16.dp, end = 16.dp), horizontalArrangement = Arrangement.Center) {
                Text(
                    stringResource(R.string.share),
                    style = MaterialTheme.typography.titleMedium, color = if (card != null) Color.Black else hidara.fg2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(26.dp))
                        .background(if (card != null) Color.White else hidara.bg1)
                        .clickable(enabled = card != null) { card?.let { scope.launch { LyricCard.share(context, it, song); onDismiss() } } }
                        .padding(vertical = 14.dp),
                )
            }
        }
    }
}

private const val MAX_LINES = 4

/** The lyric card itself, drawn on a plain canvas so it comes out the same on every phone. */
object LyricCard {
    private const val W = 1080
    private const val H = 1350
    private const val PAD = 96f

    suspend fun render(context: Context, song: Song, lines: List<Pair<String, String?>>): Bitmap = withContext(Dispatchers.Default) {
        val cover = song.thumbnail?.let { url ->
            withContext(Dispatchers.IO) {
                val request = ImageRequest.Builder(context).data(url).size(720).allowHardware(false).build()
                (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
            }
        }
        val bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.rgb(12, 12, 16))
        // The cover, blown up and blurred by a trip through a tiny copy, under a dark wash
        cover?.let {
            val tiny = Bitmap.createScaledBitmap(it, 12, 15, true)
            val wash = Bitmap.createScaledBitmap(tiny, W, H, true)
            canvas.drawBitmap(wash, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        canvas.drawRect(0f, 0f, W.toFloat(), H.toFloat(), Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, H.toFloat(), intArrayOf(0x66000000, 0x99000000.toInt(), 0xE6000000.toInt()), null, Shader.TileMode.CLAMP)
        })

        val figtree = ResourcesCompat.getFont(context, R.font.figtree) ?: Typeface.DEFAULT
        fun weight(w: Int) = if (Build.VERSION.SDK_INT >= 28) Typeface.create(figtree, w, false) else Typeface.create(figtree, if (w >= 600) Typeface.BOLD else Typeface.NORMAL)

        // The song: cover and names along the top
        val art = 150f
        cover?.let {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                    val side = minOf(it.width, it.height).toFloat()
                    val m = android.graphics.Matrix()
                    m.setScale(art / side, art / side)
                    m.postTranslate(PAD - (it.width - side) / 2 * art / side, PAD - (it.height - side) / 2 * art / side)
                    setLocalMatrix(m)
                }
            }
            canvas.drawRoundRect(RectF(PAD, PAD, PAD + art, PAD + art), 22f, 22f, paint)
        }
        val textLeft = if (cover != null) PAD + art + 32f else PAD
        val textWidth = (W - PAD - textLeft).toInt()
        val title = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 46f; typeface = weight(800) }
        val artist = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB3FFFFFF.toInt(); textSize = 38f; typeface = weight(500) }
        val titleLine = android.text.TextUtils.ellipsize(song.title, title, textWidth.toFloat(), android.text.TextUtils.TruncateAt.END).toString()
        val artistLine = android.text.TextUtils.ellipsize(song.artistLine, artist, textWidth.toFloat(), android.text.TextUtils.TruncateAt.END).toString()
        canvas.drawText(titleLine, textLeft, PAD + art / 2 - 6f, title)
        canvas.drawText(artistLine, textLeft, PAD + art / 2 + 46f, artist)

        // The lines, as big as they fit
        val width = (W - PAD * 2).toInt()
        val top = PAD + art + 80f
        val bottom = H - PAD - 90f
        var size = 84f
        var layouts: List<Pair<StaticLayout, StaticLayout?>>
        while (true) {
            val big = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = size; typeface = weight(800); letterSpacing = -0.015f }
            val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB3FFFFFF.toInt(); textSize = size * 0.46f; typeface = weight(600) }
            layouts = lines.map { (line, extra) -> layout(line, big, width, 1.08f) to extra?.let { layout(it, small, width, 1.15f) } }
            val total = layouts.sumOf { (l, e) -> l.height + (e?.height?.plus(12) ?: 0) + 34 }
            if (total <= bottom - top || size <= 40f) break
            size -= 4f
        }
        val used = layouts.sumOf { (l, e) -> l.height + (e?.height?.plus(12) ?: 0) + 34 }.toFloat()
        var y = top + ((bottom - top) - used).coerceAtLeast(0f) / 2
        layouts.forEach { (line, extra) ->
            canvas.save(); canvas.translate(PAD, y); line.draw(canvas); canvas.restore()
            y += line.height
            extra?.let {
                y += 12
                canvas.save(); canvas.translate(PAD, y); it.draw(canvas); canvas.restore()
                y += it.height
            }
            y += 34
        }

        // Signed at the bottom
        val unbounded = ResourcesCompat.getFont(context, R.font.unbounded) ?: Typeface.DEFAULT_BOLD
        val mark = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt(); textSize = 34f; typeface = unbounded }
        canvas.drawText("hidara", PAD, H - PAD, mark)
        bitmap
    }

    private fun layout(text: String, paint: TextPaint, width: Int, spacing: Float): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, spacing)
            .setIncludePad(false)
            .build()

    /** Save the card and hand it to the share sheet. */
    suspend fun share(context: Context, card: Bitmap, song: Song) {
        val file = withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "share").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            File(dir, "hidara-lyrics-${System.currentTimeMillis()}.png").also { f -> f.outputStream().use { card.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("image/png")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_TEXT, "${song.title} · ${song.artistLine}")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
