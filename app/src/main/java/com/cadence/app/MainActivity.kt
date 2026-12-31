package com.cadence.app

import android.Manifest
import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.OrientationEventListener
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.scale
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

class MainActivity : ComponentActivity() {

    private lateinit var bleManager: CadenceBleManager
    private lateinit var speedManager: SpeedLocationManager

    private val requestBlePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.values.all { it }
        if (allGranted) {
            bleManager.startScanAndConnect()
        }
    }

    private val requestLocationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            speedManager.start()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Не гасить экран, пока открыто главное окно приложения
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        bleManager = CadenceBleManager(applicationContext)
        speedManager = SpeedLocationManager(applicationContext)

        val prefs = getSharedPreferences("cadence_prefs", MODE_PRIVATE)
        val savedFontSize = prefs.getFloat("font_size_sp", 216f)

        setContent {
            CadenceApp(
                bleManager = bleManager,
                speedManager = speedManager,
                onRequestConnect = { requestBlePermissionsAndConnect() },
                onSpeedEnabled = { requestLocationPermissionAndStart() },
                onSpeedDisabled = { speedManager.stop() },
                initialFontSize = savedFontSize,
                onFontSizeChanged = { newSize ->
                    prefs.edit().putFloat("font_size_sp", newSize).apply()
                }
            )
        }
    }

    private fun requestBlePermissionsAndConnect() {
        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            arrayOf(
                Manifest.permission.BLUETOOTH,
                Manifest.permission.BLUETOOTH_ADMIN,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        }

        val allGranted = permissions.all {
            ActivityCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }

        if (allGranted) {
            bleManager.startScanAndConnect()
        } else {
            requestBlePermissionLauncher.launch(permissions)
        }
    }

    private fun requestLocationPermissionAndStart() {
        val granted = ActivityCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) {
            speedManager.start()
        } else {
            requestLocationPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // Приложение полностью закрыто -> разрываем связь с датчиком и останавливаем GPS
        bleManager.disconnect()
        speedManager.stop()
    }
}

// Цвета тем: индекс 0 = чёрная, 1 = серая, 2 = белая (порядок по кругу)
private data class ThemePalette(val background: Color, val button: Color, val text: Color)

// Рисуем цифры фиксированным базовым размером шрифта и масштабируем их через
// graphicsLayer/scale до нужного визуального размера. У Compose Text при очень
// большом fontSize разметка может "плыть" и терять центрирование, когда высота
// строки приближается к высоте контейнера. Масштабирование же всегда растягивает
// уже готовый, корректно отцентрированный текст строго от его собственного
// центра — при любом коэффициенте, без сползания и наездов.
private const val BASE_NUMBER_FONT_SIZE_SP = 96f

private val numberBaseStyle = TextStyle(
    fontSize = BASE_NUMBER_FONT_SIZE_SP.sp,
    fontWeight = FontWeight.Bold,
    lineHeight = BASE_NUMBER_FONT_SIZE_SP.sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.Both
    )
)

@Composable
private fun ScaledNumberText(
    text: String,
    color: Color,
    targetFontSizeSp: Float,
    modifier: Modifier = Modifier
) {
    val scale = targetFontSizeSp / BASE_NUMBER_FONT_SIZE_SP
    Text(
        text = text,
        color = color,
        style = numberBaseStyle,
        modifier = modifier.scale(scale)
    )
}

private object ThemeColors {
    val black = ThemePalette(
        background = Color(0xFF0A0A0A),
        button = Color(0xFF2C2C2E),
        text = Color(0xFFE0E0E0)
    )
    val gray = ThemePalette(
        background = Color(0xFF1C1C1E),
        button = Color(0xFF5A5A5C),
        text = Color(0xFFE0E0E0)
    )
    val white = ThemePalette(
        background = Color(0xFFF0F0F0),
        button = Color(0xFFFFFFFF),
        text = Color(0xFF1A1A1A)
    )

    val palettes = listOf(black, gray, white)
}

@Composable
fun CadenceApp(
    bleManager: CadenceBleManager,
    speedManager: SpeedLocationManager,
    onRequestConnect: () -> Unit,
    onSpeedEnabled: () -> Unit,
    onSpeedDisabled: () -> Unit,
    initialFontSize: Float = 216f,
    onFontSizeChanged: (Float) -> Unit = {}
) {
    // 0 = чёрная (по умолчанию), 1 = серая, 2 = белая. Круговой порядок.
    var themeIndex by remember { mutableStateOf(0) }

    val cadence by bleManager.cadence.collectAsStateSafe(0)
    val connectionState by bleManager.connectionState.collectAsStateSafe(
        CadenceBleManager.ConnectionState.DISCONNECTED
    )
    val speedKmh by speedManager.speedKmh.collectAsStateSafe(0.0)

    // Размер шрифта по умолчанию 216sp (на 80% больше исходных 120sp).
    // Сохраняется между запусками через SharedPreferences (см. MainActivity.kt).
    var fontSizeSp by remember { mutableFloatStateOf(initialFontSize) }

    // Режим отображения скорости — включается/выключается тапом двумя
    // пальцами. GPS работает только пока этот режим включён.
    var isSpeedVisible by remember { mutableStateOf(false) }

    val palette = ThemeColors.palettes[themeIndex]

    // Поворот экрана: по датчику определяем положение телефона, гасим содержимое,
    // поворачиваем экран (вместе с системной верхней строкой) и показываем снова.
    // Так системная анимация поворота не растягивает цифры
    val activity = LocalContext.current as Activity
    var wantedOrientation by remember {
        mutableIntStateOf(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
    }
    var currentOrientation by remember {
        mutableIntStateOf(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
    }
    val contentAlpha = remember { Animatable(1f) }

    DisposableEffect(activity) {
        val listener = object : OrientationEventListener(activity) {
            override fun onOrientationChanged(degrees: Int) {
                if (degrees == ORIENTATION_UNKNOWN) return
                val nearest = ((degrees + 45) / 90 * 90) % 360
                // Переключаемся только ближе 30° к новому положению, чтобы не дёргалось
                if (abs((degrees - nearest + 540) % 360 - 180) > 30) return
                wantedOrientation = when (nearest) {
                    90 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                    180 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
                    270 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }
            }
        }
        listener.enable()
        onDispose { listener.disable() }
    }

    LaunchedEffect(wantedOrientation) {
        if (wantedOrientation != currentOrientation) {
            contentAlpha.animateTo(0f, tween(durationMillis = 150))
            delay(50L) // чтобы пустой кадр успел отрисоваться
            currentOrientation = wantedOrientation
            activity.requestedOrientation = wantedOrientation
            delay(500L) // пока идёт системная анимация
        }
        contentAlpha.animateTo(1f, tween(durationMillis = 250))
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = palette.background
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = contentAlpha.value }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)

                        var maxPointers = 1
                        var isZoomGesture = false
                        var threeFingerHandled = false
                        var startDistance = 0f
                        var prevDistance = 0f
                        var hasMoved = false
                        var lastEventTime = down.uptimeMillis
                        val startPositions = mutableMapOf(down.id to down.position)

                        while (true) {
                            val event = awaitPointerEvent(pass = PointerEventPass.Main)
                            event.changes.forEach { change ->
                                val start = startPositions.getOrPut(change.id) { change.position }
                                if ((change.position - start).getDistance() > viewConfiguration.touchSlop) {
                                    hasMoved = true
                                }
                                lastEventTime = change.uptimeMillis
                            }
                            val pressed = event.changes.filter { it.pressed }
                            maxPointers = maxOf(maxPointers, pressed.size)

                            when {
                                pressed.size >= 3 -> {
                                    // Три и более одновременных касания -> следующая тема
                                    // по кругу. Срабатывает один раз за жест.
                                    if (!threeFingerHandled && !isZoomGesture) {
                                        themeIndex = (themeIndex + 1) % 3
                                        threeFingerHandled = true
                                    }
                                    pressed.forEach { it.consume() }
                                }
                                pressed.size == 2 && !threeFingerHandled -> {
                                    val p1 = pressed[0].position
                                    val p2 = pressed[1].position
                                    val dx = p1.x - p2.x
                                    val dy = p1.y - p2.y
                                    val distance = sqrt(dx * dx + dy * dy)

                                    if (startDistance == 0f) startDistance = distance

                                    // Масштабирование начинается, только когда расстояние между
                                    // пальцами заметно изменилось, иначе это может быть тап
                                    if (!isZoomGesture &&
                                        abs(distance - startDistance) > viewConfiguration.touchSlop
                                    ) {
                                        isZoomGesture = true
                                    } else if (isZoomGesture && prevDistance > 0f) {
                                        val zoomChange = distance / prevDistance
                                        fontSizeSp =
                                            (fontSizeSp * zoomChange).coerceIn(30f, 500f)
                                    }
                                    prevDistance = distance
                                    pressed.forEach { it.consume() }
                                }
                            }

                            if (pressed.isEmpty()) {
                                break
                            }
                        }

                        when {
                            isZoomGesture -> {
                                // Жест масштабирования завершён — сохраняем итоговый размер
                                onFontSizeChanged(fontSizeSp)
                            }
                            // Короткий тап двумя пальцами без движения -> скорость
                            maxPointers == 2 && !hasMoved &&
                                    lastEventTime - down.uptimeMillis < 350L -> {
                                isSpeedVisible = !isSpeedVisible
                                if (isSpeedVisible) {
                                    onSpeedEnabled()
                                } else {
                                    onSpeedDisabled()
                                }
                            }
                        }
                    }
                }
        ) {
            if (isSpeedVisible) {
                // Экран поровну пополам, без разделительных линий.
                // Вертикально: сверху каденс, снизу скорость.
                // Горизонтально: слева каденс, справа скорость
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val isLandscape = maxWidth > maxHeight

                    val cadenceHalf: @Composable (Modifier) -> Unit = { halfModifier ->
                        Box(
                            modifier = halfModifier.clipToBounds(),
                            contentAlignment = Alignment.Center
                        ) {
                            ScaledNumberText(
                                text = cadence.toString(),
                                color = palette.text,
                                targetFontSizeSp = fontSizeSp
                            )
                        }
                    }
                    val speedHalf: @Composable (Modifier) -> Unit = { halfModifier ->
                        Box(
                            modifier = halfModifier.clipToBounds(),
                            contentAlignment = Alignment.Center
                        ) {
                            ScaledNumberText(
                                text = speedKmh.roundToInt().toString(),
                                color = palette.text,
                                targetFontSizeSp = fontSizeSp
                            )
                        }
                    }

                    if (isLandscape) {
                        Row(modifier = Modifier.fillMaxSize()) {
                            cadenceHalf(Modifier.fillMaxHeight().weight(1f))
                            speedHalf(Modifier.fillMaxHeight().weight(1f))
                        }
                    } else {
                        Column(modifier = Modifier.fillMaxSize()) {
                            cadenceHalf(Modifier.fillMaxWidth().weight(1f))
                            speedHalf(Modifier.fillMaxWidth().weight(1f))
                        }
                    }
                }
            } else {
                ScaledNumberText(
                    text = cadence.toString(),
                    color = palette.text,
                    targetFontSizeSp = fontSizeSp,
                    modifier = Modifier.align(Alignment.Center)
                )
            }

            // Кнопка подключения — правый нижний угол, видна только если не подключено
            if (connectionState != CadenceBleManager.ConnectionState.CONNECTED) {
                val buttonText = when (connectionState) {
                    CadenceBleManager.ConnectionState.SCANNING -> "Поиск..."
                    CadenceBleManager.ConnectionState.CONNECTING -> "Подключение..."
                    else -> "Подключить"
                }

                Button(
                    onClick = { onRequestConnect() },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.button),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(24.dp)
                ) {
                    Text(text = buttonText, color = palette.text)
                }
            }
        }
    }
}
