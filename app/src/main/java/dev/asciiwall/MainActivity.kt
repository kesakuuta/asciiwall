package dev.asciiwall

import android.app.WallpaperManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlin.math.min
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AsciiTheme { Root() } }
    }
}

private val Mono = FontFamily.Monospace

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Root(vm: MainViewModel = viewModel()) {
    val ctx = LocalContext.current
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) {
        val m = vm.message
        if (m != null) {
            snack.showSnackbar(m)
            vm.message = null
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.pick(uri)
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.pickPhoto(uri)
    }
    val pickVideo = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }
    val pickPhoto = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    val pickCurrentType = { if (vm.isPhoto) pickPhoto() else pickVideo() }

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var exportRes by rememberSaveable { mutableIntStateOf(0) }
    var withAudio by rememberSaveable { mutableStateOf(true) }
    var previewFps by rememberSaveable { mutableIntStateOf(15) }
    val clip = vm.clip

    val setWallpaper = {
        vm.saveForWallpaper {
            val change = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(
                WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                ComponentName(ctx, AsciiWallpaperService::class.java),
            )
            try {
                ctx.startActivity(change)
            } catch (e: ActivityNotFoundException) {
                try {
                    ctx.startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
                } catch (e2: ActivityNotFoundException) {
                    vm.message = "На этом устройстве нет выбора живых обоев"
                }
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (clip != null) {
                ActionBar(
                    vm = vm,
                    isPhoto = vm.isPhoto,
                    onWallpaper = setWallpaper,
                    onExport = {
                        if (vm.isPhoto) vm.exportPng(if (exportRes == 0) 1080 else 1440)
                        else vm.exportMp4(withAudio, if (exportRes == 0) 720 else 1080)
                    },
                )
            }
        },
    ) { pad ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(pad)) {
            val previewH = (maxHeight * 0.40f).coerceIn(220.dp, 400.dp)
            Column(Modifier.fillMaxSize()) {
                Header(hasVideo = clip != null, isPhoto = vm.isPhoto, busy = vm.busy, onPick = pickCurrentType)
                Preview(vm, previewH, previewFps, onEmptyClick = pickVideo)
                if (clip != null && !vm.isPhoto) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("предпросмотр", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FilterChip(
                            selected = previewFps == 15,
                            onClick = { previewFps = 15 },
                            label = { Text("15 fps") },
                            modifier = Modifier.padding(start = 8.dp),
                        )
                        FilterChip(
                            selected = previewFps == 30,
                            onClick = { previewFps = 30 },
                            label = { Text("30 fps") },
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }
                StatusLine(vm)

                if (clip == null) {
                    Empty(onPickVideo = pickVideo, onPickPhoto = pickPhoto)
                } else {
                    PrimaryTabRow(
                        selectedTabIndex = tab,
                        containerColor = Color.Transparent,
                    ) {
                        (if (vm.isPhoto) listOf("Стиль", "Фото", "Экспорт") else listOf("Стиль", "Видео", "Экспорт")).forEachIndexed { i, t ->
                            Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) })
                        }
                    }
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        when (tab) {
                            0 -> StyleTab(vm)
                            1 -> if (vm.isPhoto) PhotoTab(vm) else VideoTab(vm)
                            else -> ExportTab(
                                clip = clip,
                                isPhoto = vm.isPhoto,
                                res = exportRes,
                                onRes = { exportRes = it },
                                audio = withAudio,
                                onAudio = { withAudio = it },
                            )
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ шапка и превью

@Composable
private fun Header(hasVideo: Boolean, isPhoto: Boolean, busy: Boolean, onPick: () -> Unit) {
    val cursor by rememberInfiniteTransition(label = "cursor").animateFloat(
        initialValue = 1f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(600), RepeatMode.Reverse),
        label = "cursorAlpha",
    )
    Row(
        Modifier.fillMaxWidth().height(64.dp).padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "ascii_wall",
                fontFamily = Mono,
                fontWeight = FontWeight.Medium,
                style = MaterialTheme.typography.titleLarge,
            )
            Box(
                Modifier
                    .padding(start = 4.dp)
                    .size(width = 10.dp, height = 20.dp)
                    .alpha(cursor)
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
        if (hasVideo) {
            TextButton(onClick = onPick, enabled = !busy) { Text(if (isPhoto) "Другое фото" else "Другое видео") }
        }
    }
}

@Composable
private fun Preview(vm: MainViewModel, height: androidx.compose.ui.unit.Dp, previewFps: Int, onEmptyClick: () -> Unit) {
    val clip = vm.clip
    val shown = remember(clip) { clip?.preview(64) ?: vm.demo }
    val ratio = shown.aspect
    BoxWithConstraints(Modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) {
        val availW = maxWidth - 32.dp
        val boxH = min(height.value, availW.value / ratio).dp
        val boxW = boxH * ratio
        Box(
            modifier = Modifier
                .width(boxW)
                .height(boxH)
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF050706))
                .then(if (clip == null) Modifier.clickable(onClick = onEmptyClick) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            AsciiView(shown, vm.style, Modifier.fillMaxSize(), previewFps)

            val p = vm.scanProgress
            if (p != null) {
                Box(
                    Modifier.fillMaxSize().background(Color(0xCC050706)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        Modifier.padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "сканирую  ${(p * 100).roundToInt()}%",
                            fontFamily = Mono,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                        OutlinedButton(onClick = { vm.cancelScan() }) { Text("Отмена") }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusLine(vm: MainViewModel) {
    val c = vm.clip
    val text = if (c == null) {
        "демо"
    } else if (vm.isPhoto) {
        buildString {
            append("${c.cols}×${c.rows} · фото")
            vm.scanSeconds?.let { append(" · обработка %.1f с".format(it)) }
        }
    } else {
        val dur = c.frameCount / c.fps
        buildString {
            append("${c.cols}×${c.rows} · ${c.fps.roundToInt()} fps · ${c.frameCount} кадр. · %.1f с".format(dur))
            vm.scanSeconds?.let { append(" · скан %.1f с".format(it)) }
        }
    }
    Text(
        text,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp),
        fontFamily = Mono,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

/** Рисует клип прямо на Canvas Compose (аппаратный, чёткий в любом размере), кадр берётся по времени. */
@Composable
private fun AsciiView(clip: AsciiClip, style: RenderSettings, modifier: Modifier, previewFps: Int) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val ctx = LocalContext.current
    val renderer = remember(clip, size, style.glyphPackId, GlyphPacks.cellAspect(style)) {
        if (size.width > 0 && size.height > 0) {
            val pack = GlyphPacks.get(style.glyphPackId)
            AsciiRenderer(clip, style, size.width, size.height, pack, GlyphPacks.typeface(ctx, pack.id))
        } else null
    }
    var frame by remember(clip) { mutableIntStateOf(0) }

    LaunchedEffect(clip, previewFps) {
        if (clip.frameCount <= 1) return@LaunchedEffect
        val intervalMs = (1000L / previewFps.coerceIn(15, 30)).coerceAtLeast(1L)
        val start = System.nanoTime()
        while (true) {
            delay(intervalMs)
            val elapsed = System.nanoTime() - start
            val f = ((elapsed / 1_000_000_000.0) * clip.fps).toInt() % clip.frameCount
            if (f != frame) frame = f
        }
    }

    Canvas(modifier.onSizeChanged { size = it }) {
        val r = renderer
        if (r != null) {
            r.settings = style
            r.draw(drawContext.canvas.nativeCanvas, frame)
        }
    }
}

@Composable
private fun Empty(onPickVideo: () -> Unit, onPickPhoto: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "Преврати видео или фото в ASCII. Настрой стиль, поставь на обои или сохрани результат.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Button(onClick = onPickVideo, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Text("Выбрать видео")
        }
        OutlinedButton(onClick = onPickPhoto, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Text("Выбрать фото")
        }
    }
}

// ------------------------------------------------------------------ вкладки

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StyleTab(vm: MainViewModel) {
    val s = vm.style
    Group("Пресеты") {
        ChipRow(Looks.presetNames, vm.selectedPreset) { vm.applyPreset(it) }
        OutlinedButton(onClick = { vm.randomizeStyle() }, modifier = Modifier.fillMaxWidth()) {
            Text("Случайный стиль")
        }
        OutlinedButton(onClick = { vm.saveCurrentPreset() }, modifier = Modifier.fillMaxWidth()) {
            Text("Сохранить текущий стиль")
        }
        if (vm.savedPresets.isNotEmpty()) {
            Text("Мои пресеты", style = MaterialTheme.typography.labelLarge)
            ChipRow(vm.savedPresets.map { it.first }, -1) { vm.applySavedPreset(it) }
        }
    }
    Group("Язык символов") {
        GlyphPacks.all.forEach { pack ->
            val installed = pack.id in vm.installedGlyphPacks
            val progress = vm.glyphPackProgress[pack.id]
            val downloading = pack.id in vm.glyphPackProgress
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(pack.name, style = MaterialTheme.typography.titleSmall)
                    Text(pack.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (downloading) {
                        if (progress != null) {
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 5.dp))
                        }
                    }
                }
                if (s.glyphPackId == pack.id) {
                    Text("выбран", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                } else if (installed) {
                    TextButton(onClick = { vm.updateStyle(s.copy(glyphPackId = pack.id)) }) { Text("выбрать") }
                } else {
                    TextButton(onClick = { vm.downloadGlyphPack(pack.id) }, enabled = !downloading) {
                        Text(if (downloading) "загрузка" else "загрузить")
                    }
                }
                if (installed && pack.id != "english" && s.glyphPackId != pack.id) {
                    TextButton(onClick = { vm.removeGlyphPack(pack.id) }) { Text("удалить") }
                }
            }
        }
        Text(
            "языковые наборы используют собственную шкалу символов и ширину ячейки. шрифт хранится локально после загрузки.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Group("Свои символы и emoji") {
        Text(
            "вставь любые emoji, знаки или символы из разных языков. порядок слева направо задаёт переход от светлых к плотным.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = s.customGlyphs,
            onValueChange = { vm.updateStyle(s.copy(customGlyphs = GlyphPacks.splitGraphemes(it).take(500).joinToString(""))) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Мой набор символов") },
            placeholder = { Text("😀✨🔥░▒▓█あ漢字") },
            minLines = 2,
            maxLines = 4,
        )
        val selectedGlyphs = remember(s.customGlyphs) { GlyphPacks.splitGraphemes(s.customGlyphs).toSet() }
        Text("выбери отдельные emoji и знаки:", style = MaterialTheme.typography.labelMedium)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            (GlyphPacks.splitGraphemes(GlyphPacks.EMOJI_GLYPHS) +
                GlyphPacks.splitGraphemes(GlyphPacks.SYMBOL_GLYPHS)).forEach { glyph ->
                FilterChip(
                    selected = glyph in selectedGlyphs,
                    onClick = {
                        vm.updateStyle(s.copy(customGlyphs = GlyphPacks.toggleGlyph(s.customGlyphs, glyph)))
                    },
                    label = { Text(glyph) },
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FilterChip(
                selected = false,
                onClick = { vm.updateStyle(s.copy(customGlyphs = GlyphPacks.mergeGlyphs(s.customGlyphs, GlyphPacks.EMOJI_GLYPHS))) },
                label = { Text("добавить emoji") },
            )
            FilterChip(
                selected = false,
                onClick = { vm.updateStyle(s.copy(customGlyphs = GlyphPacks.mergeGlyphs(s.customGlyphs, GlyphPacks.SYMBOL_GLYPHS))) },
                label = { Text("символы") },
            )
            FilterChip(
                selected = false,
                onClick = { vm.updateStyle(s.copy(customGlyphs = GlyphPacks.mergeGlyphs(s.customGlyphs, GlyphPacks.CYRILLIC_GLYPHS))) },
                label = { Text("кириллица") },
            )
            FilterChip(
                selected = false,
                onClick = { vm.updateStyle(s.copy(customGlyphs = GlyphPacks.mergeGlyphs(s.customGlyphs, GlyphPacks.GREEK_GLYPHS))) },
                label = { Text("греческий") },
            )
            FilterChip(
                selected = false,
                onClick = { vm.updateStyle(s.copy(customGlyphs = GlyphPacks.mergeGlyphs(s.customGlyphs, GlyphPacks.get("japanese").glyphs.joinToString("")))) },
                label = { Text("японский") },
            )
            FilterChip(
                selected = false,
                onClick = { vm.updateStyle(s.copy(customGlyphs = GlyphPacks.mergeGlyphs(s.customGlyphs, GlyphPacks.get("chinese-simplified").glyphs.joinToString("")))) },
                label = { Text("中文") },
            )
            if (s.customGlyphs.isNotEmpty()) {
                FilterChip(
                    selected = false,
                    onClick = { vm.updateStyle(s.copy(customGlyphs = "")) },
                    label = { Text("сбросить набор") },
                )
            }
        }
    }
    if (s.glyphPackId == "english" && s.customGlyphs.isEmpty()) {
        Group("Стандартный набор") {
            ChipRow(Looks.charsetNames, s.charset) { vm.updateStyle(s.copy(charset = it)) }
        }
    }
    Group("Цвет  ·  ${Looks.paletteNames[s.palette]}") {
        PaletteRow(s.palette) { vm.updateStyle(s.copy(palette = it)) }
    }
    Group("Тон") {
        LabeledSlider("Контраст", "%.2f".format(s.contrast), s.contrast, 0.5f..2.5f) {
            vm.updateStyle(s.copy(contrast = it))
        }
        LabeledSlider("Яркость", "%+.2f".format(s.brightness), s.brightness, -0.5f..0.5f) {
            vm.updateStyle(s.copy(brightness = it))
        }
        LabeledSlider("Свечение", "%.2f".format(s.glow), s.glow, 0f..1f) {
            vm.updateStyle(s.copy(glow = it))
        }
        SwitchRow("Инверсия", s.invert) { vm.updateStyle(s.copy(invert = it)) }
    }
}

@Composable
private fun VideoTab(vm: MainViewModel) {
    val p = vm.params
    var experimental120 by rememberSaveable { mutableStateOf(p.fps > 60) }
    val maxFps = if (experimental120) 120 else 60
    Group("Сетка") {
        LabeledSlider("Детализация", "${p.cols} столбцов", p.cols.toFloat(), 40f..140f, steps = 9) {
            vm.updateParams(p.copy(cols = ((it / 10f).roundToInt() * 10)))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("120 FPS (экспериментально)", style = MaterialTheme.typography.labelLarge)
                Text(
                    "может греть телефон и пропускать кадры",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = experimental120,
                enabled = !vm.busy,
                onCheckedChange = {
                    experimental120 = it
                    if (!it && vm.params.fps > 60) vm.updateParams(vm.params.copy(fps = 60))
                },
            )
        }
        LabeledSlider(
            "Частота кадров",
            "${p.fps.coerceAtMost(maxFps)} fps",
            p.fps.coerceAtMost(maxFps).toFloat(),
            8f..maxFps.toFloat(),
            steps = maxFps - 9,
        ) {
            vm.updateParams(p.copy(fps = it.roundToInt()))
        }
        LabeledSlider("Длительность", "${p.seconds} с", p.seconds.toFloat(), 3f..30f, steps = 26) {
            vm.updateParams(p.copy(seconds = it.roundToInt()))
        }
    }
    Group("Формат кадра") {
        ChipRow(AspectMode.values().map { it.label }, p.aspect.ordinal) {
            vm.updateParams(p.copy(aspect = AspectMode.values()[it]))
        }
    }
    Button(
        onClick = { vm.renderAgain() },
        enabled = !vm.busy,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(if (vm.needsRender) "Рендер заново" else "Пересчитать видео")
    }
    Text(
        if (vm.needsRender) {
            "Изменения ждут рендера. предпросмотр не запускает полную обработку."
        } else {
            "Изменение параметров не запускает рендер автоматически."
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun PhotoTab(vm: MainViewModel) {
    val p = vm.params
    Group("Сетка") {
        LabeledSlider("Детализация", "${p.cols} столбцов", p.cols.toFloat(), 40f..140f, steps = 9) {
            vm.updateParams(p.copy(cols = ((it / 10f).roundToInt() * 10)))
        }
    }
    Group("Формат кадра") {
        ChipRow(AspectMode.values().map {
            if (it == AspectMode.SOURCE) "Как в исходнике" else it.label
        }, p.aspect.ordinal) {
            vm.updateParams(p.copy(aspect = AspectMode.values()[it]))
        }
    }
    Text(
        "Фото обрабатывается один раз. Частота кадров и длительность здесь не нужны.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ExportTab(
    clip: AsciiClip,
    isPhoto: Boolean,
    res: Int,
    onRes: (Int) -> Unit,
    audio: Boolean,
    onAudio: (Boolean) -> Unit,
) {
    val shortSide = if (isPhoto) { if (res == 0) 1080 else 1440 } else { if (res == 0) 720 else 1080 }
    val (w, h) = Mp4Exporter.outputSize(clip.aspect, shortSide)
    Group(if (isPhoto) "Размер изображения" else "Разрешение") {
        ChipRow(if (isPhoto) listOf("1080p", "1440p") else listOf("720p", "1080p"), res, onRes)
        Text(
            if (isPhoto) "$w×$h · PNG" else "$w×$h · ${clip.fps.roundToInt()} fps · H.264",
            fontFamily = Mono,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (!isPhoto) {
        Group("Звук") {
            SwitchRow("Взять звук из оригинала", audio, onAudio)
            Text(
                "Копируется без перекодирования, если дорожка AAC.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    Text(
        "Файл появится в галерее, папка ASCII Wall.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

// ------------------------------------------------------------------ нижняя панель

@Composable
private fun ActionBar(vm: MainViewModel, isPhoto: Boolean, onWallpaper: () -> Unit, onExport: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.navigationBarsPadding().padding(16.dp)) {
            val ep = vm.exportProgress
            val outputReady = !vm.busy && (isPhoto || !vm.needsRender)
            if (vm.needsRender && !isPhoto && ep == null) {
                Text(
                    "есть неприменённые параметры. сначала нажми «Рендер заново» во вкладке «Видео».",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            if (ep != null) {
                Row(
                    Modifier.fillMaxWidth().height(52.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (isPhoto) "сохраняю PNG  ${(ep * 100).roundToInt()}%" else "кодирую MP4  ${(ep * 100).roundToInt()}%",
                            fontFamily = Mono,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        LinearProgressIndicator(progress = { ep }, modifier = Modifier.fillMaxWidth())
                    }
                    TextButton(onClick = { vm.cancelExport() }) { Text("Отмена") }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = onWallpaper,
                        enabled = outputReady,
                        modifier = Modifier.weight(1f).height(52.dp),
                    ) { Text("На обои") }
                    FilledTonalButton(
                        onClick = onExport,
                        enabled = outputReady,
                        modifier = Modifier.weight(1f).height(52.dp),
                    ) { Text(if (isPhoto) "В PNG" else "В MP4") }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ мелкие блоки

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        content()
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onChange: (Float) -> Unit,
) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(
                valueText,
                fontFamily = Mono,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps)
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipRow(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEachIndexed { i, o ->
            FilterChip(selected = i == selected, onClick = { onSelect(i) }, label = { Text(o) })
        }
    }
}

@Composable
private fun PaletteRow(selected: Int, onSelect: (Int) -> Unit) {
    val rainbow = Brush.sweepGradient(
        listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Looks.paletteColors.forEachIndexed { i, c ->
            val fill: Brush = if (i == Looks.PALETTE_ORIGINAL) rainbow else SolidColor(Color(c))
            val ring = if (i == selected) MaterialTheme.colorScheme.primary else Color.Transparent
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .border(2.dp, ring, CircleShape)
                    .clickable { onSelect(i) }
                    .semantics { contentDescription = Looks.paletteNames[i] },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(34.dp).clip(CircleShape).background(fill))
            }
        }
    }
}
