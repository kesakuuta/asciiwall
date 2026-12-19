package dev.asciiwall

import android.app.WallpaperManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Canvas
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AsciiTheme { Root() } }
    }
}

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
    val pickVideo = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("ASCII Wall", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Видео в символы. Обои или MP4.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item { PreviewBox(vm) }
            item {
                Button(
                    onClick = pickVideo,
                    enabled = !vm.busy,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Text(if (vm.clip == null) "Выбрать видео" else "Выбрать другое видео") }
            }
            if (vm.clip != null) {
                item { StyleCard(vm) }
                item { ScanCard(vm) }
                item { OutputCard(vm, onWallpaper = {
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
                }) }
            }
        }
    }
}

@Composable
private fun PreviewBox(vm: MainViewModel) {
    val clip = vm.clip
    val ratio = clip?.aspect ?: 0.5625f
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val maxH = 440.dp
        val boxW = if (ratio > maxWidth / maxH) maxWidth else maxH * ratio
        val boxH = boxW / ratio
        Box(
            modifier = Modifier
                .width(boxW)
                .height(boxH)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xFF050706)),
            contentAlignment = Alignment.Center,
        ) {
            if (clip != null) {
                AsciiPreview(clip, vm.style, Modifier.fillMaxSize())
            } else {
                Text(
                    "Видео не выбрано",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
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
                        Text("Сканирую кадры  ${(p * 100).roundToInt()}%", style = MaterialTheme.typography.bodyMedium)
                        LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                        OutlinedButton(onClick = { vm.cancel() }) { Text("Отмена") }
                    }
                }
            }
        }
    }
}

@Composable
private fun AsciiPreview(clip: AsciiClip, style: RenderSettings, modifier: Modifier) {
    val outW = 360
    val outH = (outW / clip.aspect).roundToInt().coerceAtLeast(64)
    val bmp = remember(clip) { Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888) }
    val renderer = remember(clip) { AsciiRenderer(clip, style, outW, outH) }
    var tick by remember { mutableIntStateOf(0) }

    LaunchedEffect(clip, style) {
        renderer.settings = style
        val canvas = AndroidCanvas(bmp)
        var i = 0
        while (isActive) {
            renderer.draw(canvas, i)
            tick++
            i++
            delay((1000f / clip.fps).toLong())
        }
    }

    Canvas(modifier) {
        val t = tick
        if (t >= 0) {
            drawIntoCanvas {
                drawImage(
                    bmp.asImageBitmap(),
                    dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                )
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    enabled: Boolean = true,
    onChange: (Float) -> Unit,
) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(
                valueText,
                style = MaterialTheme.typography.labelLarge,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps, enabled = enabled)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipRow(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { i, o ->
            FilterChip(selected = i == selected, onClick = { onSelect(i) }, label = { Text(o) })
        }
    }
}

@Composable
private fun StyleCard(vm: MainViewModel) {
    val s = vm.style
    SectionCard("Стиль") {
        Text("Пресеты", style = MaterialTheme.typography.labelLarge)
        ChipRow(Looks.presetNames, vm.selectedPreset) { vm.applyPreset(it) }
        OutlinedButton(
            onClick = { vm.randomizeStyle() },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Случайный стиль") }
        OutlinedButton(
            onClick = { vm.saveCurrentPreset() },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Сохранить текущий стиль") }
        if (vm.savedPresets.isNotEmpty()) {
            Text("Мои пресеты", style = MaterialTheme.typography.labelLarge)
            ChipRow(vm.savedPresets.map { it.first }, -1) { vm.applySavedPreset(it) }
        }

        Text("Символы", style = MaterialTheme.typography.labelLarge)
        ChipRow(Looks.charsetNames, s.charset) { vm.updateStyle(s.copy(charset = it)) }
        Text("Цвет", style = MaterialTheme.typography.labelLarge)
        ChipRow(Looks.paletteNames, s.palette) { vm.updateStyle(s.copy(palette = it)) }
        LabeledSlider("Контраст", "%.2f".format(s.contrast), s.contrast, 0.5f..2.5f) {
            vm.updateStyle(s.copy(contrast = it))
        }
        LabeledSlider("Яркость", "%+.2f".format(s.brightness), s.brightness, -0.5f..0.5f) {
            vm.updateStyle(s.copy(brightness = it))
        }
        LabeledSlider("Свечение", "%.2f".format(s.glow), s.glow, 0f..1f) {
            vm.updateStyle(s.copy(glow = it))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Инверсия", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            Switch(checked = s.invert, onCheckedChange = { vm.updateStyle(s.copy(invert = it)) })
        }
    }
}

@Composable
private fun ScanCard(vm: MainViewModel) {
    val p = vm.params
    var experimental120 by remember { mutableStateOf(vm.params.fps > 60) }
    val maxFps = if (experimental120) 120 else 60
    SectionCard("Сканирование") {
        LabeledSlider("Детализация (столбцов)", "${p.cols}", p.cols.toFloat(), 40f..140f, steps = 9, enabled = !vm.busy) {
            vm.params = p.copy(cols = ((it / 10f).roundToInt() * 10))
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
                    if (!it && vm.params.fps > 60) vm.params = vm.params.copy(fps = 60)
                },
            )
        }
        LabeledSlider(
            "Кадров в секунду",
            "${p.fps}",
            p.fps.coerceAtMost(maxFps).toFloat(),
            8f..maxFps.toFloat(),
            steps = maxFps - 9,
            enabled = !vm.busy,
        ) {
            vm.params = p.copy(fps = it.roundToInt())
        }
        Text(
            if (experimental120) "режим 120 FPS включён. результат зависит от частоты экрана, декодера и нагрузки."
            else "доступно до 60 FPS.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LabeledSlider("Длительность, с", "${p.seconds}", p.seconds.toFloat(), 3f..30f, steps = 26, enabled = !vm.busy) {
            vm.params = p.copy(seconds = it.roundToInt())
        }
        Text("Формат кадра", style = MaterialTheme.typography.labelLarge)
        ChipRow(AspectMode.values().map { it.label }, p.aspect.ordinal) {
            vm.params = p.copy(aspect = AspectMode.values()[it])
        }
        if (vm.dirty) {
            FilledTonalButton(onClick = { vm.scan() }, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) {
                Text("Пересканировать с новыми параметрами")
            }
        }
    }
}

@Composable
private fun OutputCard(vm: MainViewModel, onWallpaper: () -> Unit) {
    var audio by remember { mutableStateOf(true) }
    var res by remember { mutableIntStateOf(0) }
    val exporting = vm.exportProgress

    SectionCard("Результат") {
        Button(
            onClick = onWallpaper,
            enabled = !vm.busy,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) { Text("Поставить на обои") }

        Text("Экспорт в MP4", style = MaterialTheme.typography.labelLarge)
        ChipRow(listOf("720p", "1080p"), res) { res = it }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Звук из оригинала", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(checked = audio, onCheckedChange = { audio = it })
        }
        if (exporting != null) {
            LinearProgressIndicator(progress = { exporting }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { vm.cancel() }, modifier = Modifier.fillMaxWidth()) {
                Text("Отменить экспорт  ${(exporting * 100).roundToInt()}%")
            }
        } else {
            OutlinedButton(
                onClick = { vm.exportMp4(audio, if (res == 0) 720 else 1080) },
                enabled = !vm.busy,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text("Сохранить MP4") }
        }
    }
}
