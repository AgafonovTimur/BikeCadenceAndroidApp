package com.cadence.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.view.OrientationEventListener
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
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

    // Системную верхнюю строку скрываем (вместо неё своя). Свайп сверху показывает её временно
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            WindowCompat.getInsetsController(window, window.decorView).apply {
                systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.statusBars())
            }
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
    modifier: Modifier = Modifier,
    angle: Float = 0f
) {
    val scale = targetFontSizeSp / BASE_NUMBER_FONT_SIZE_SP
    Text(
        text = text,
        color = color,
        style = numberBaseStyle,
        modifier = modifier.rotate(angle).scale(scale)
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

    // Режим отображения скорости — включается/выключается тремя одновременными
    // касаниями экрана. GPS работает только пока этот режим включён.
    var isSpeedVisible by remember { mutableStateOf(false) }

    val palette = ThemeColors.palettes[themeIndex]

    // Экран приложения всегда вертикальный, а поворачиваются сами элементы — по датчику.
    // phonePosition: 0 = вертикально, 90 = верх телефона смотрит вправо,
    // 180 = вверх ногами, 270 = верх телефона смотрит влево
    var phonePosition by remember { mutableIntStateOf(0) }
    var targetAngle by remember { mutableFloatStateOf(0f) }
    val context = LocalContext.current
    DisposableEffect(context) {
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(degrees: Int) {
                if (degrees == ORIENTATION_UNKNOWN) return
                val nearest = ((degrees + 45) / 90 * 90) % 360
                // Переключаемся только ближе 30° к новому положению, чтобы не дёргалось
                val offset = abs((degrees - nearest + 540) % 360 - 180)
                if (offset > 30 || nearest == phonePosition) return
                phonePosition = nearest
                // Поворачиваем по кратчайшему пути
                targetAngle += (-nearest - targetAngle + 540f).mod(360f) - 180f
            }
        }
        listener.enable()
        onDispose { listener.disable() }
    }
    val angle by animateFloatAsState(
        targetValue = targetAngle,
        animationSpec = tween(durationMillis = 300),
        label = "rotation"
    )

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = palette.background
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)

                        var totalDrag = 0f
                        var isZoomGesture = false
                        var threeFingerHandled = false
                        var prevDistance = 0f

                        while (true) {
                            val event = awaitPointerEvent(pass = PointerEventPass.Main)
                            val pressed = event.changes.filter { it.pressed }

                            when {
                                pressed.size >= 3 -> {
                                    // Три и более одновременных касания -> переключаем
                                    // отображение скорости. Срабатывает один раз за жест.
                                    if (!threeFingerHandled) {
                                        isSpeedVisible = !isSpeedVisible
                                        if (isSpeedVisible) {
                                            onSpeedEnabled()
                                        } else {
                                            onSpeedDisabled()
                                        }
                                        threeFingerHandled = true
                                    }
                                    pressed.forEach { it.consume() }
                                }
                                pressed.size == 2 && !threeFingerHandled -> {
                                    // Два пальца на экране -> режим масштабирования,
                                    // работает в любой точке экрана
                                    isZoomGesture = true
                                    val p1 = pressed[0].position
                                    val p2 = pressed[1].position
                                    val dx = p1.x - p2.x
                                    val dy = p1.y - p2.y
                                    val distance = sqrt(dx * dx + dy * dy)

                                    if (prevDistance > 0f) {
                                        val zoomChange = distance / prevDistance
                                        fontSizeSp =
                                            (fontSizeSp * zoomChange).coerceIn(30f, 500f)
                                    }
                                    prevDistance = distance
                                    pressed.forEach { it.consume() }
                                }
                                pressed.size == 1 && !isZoomGesture && !threeFingerHandled -> {
                                    // Один палец в любой точке экрана — свайп смены темы
                                    val change = pressed[0]
                                    // Свайп считаем по горизонтали с точки зрения пользователя
                                    val delta = change.positionChange()
                                    totalDrag += when (phonePosition) {
                                        90 -> -delta.y
                                        180 -> -delta.x
                                        270 -> delta.y
                                        else -> delta.x
                                    }
                                    change.consume()
                                }
                            }

                            if (pressed.isEmpty()) {
                                break
                            }
                        }

                        when {
                            threeFingerHandled -> {
                                // Переключение скорости уже обработано выше
                            }
                            isZoomGesture -> {
                                // Жест масштабирования завершён — сохраняем итоговый размер
                                onFontSizeChanged(fontSizeSp)
                            }
                            else -> {
                                when {
                                    totalDrag < -100f -> {
                                        // свайп влево -> предыдущая тема по кругу
                                        themeIndex = (themeIndex + 2) % 3
                                    }
                                    totalDrag > 100f -> {
                                        // свайп вправо -> следующая тема по кругу
                                        themeIndex = (themeIndex + 1) % 3
                                    }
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
                val swapped = phonePosition == 90 || phonePosition == 180
                Column(modifier = Modifier.fillMaxSize()) {
                    listOf(swapped, !swapped).forEach { showsSpeed ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .clipToBounds(),
                            contentAlignment = Alignment.Center
                        ) {
                            Crossfade(
                                targetState = showsSpeed,
                                animationSpec = tween(durationMillis = 300),
                                label = "half"
                            ) { isSpeed ->
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    ScaledNumberText(
                                        text = if (isSpeed) speedKmh.roundToInt().toString()
                                        else cadence.toString(),
                                        color = palette.text,
                                        targetFontSizeSp = fontSizeSp,
                                        angle = angle
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                ScaledNumberText(
                    text = cadence.toString(),
                    color = palette.text,
                    targetFontSizeSp = fontSizeSp,
                    modifier = Modifier.align(Alignment.Center),
                    angle = angle
                )
            }

            val statusAlpha by animateFloatAsState(
                targetValue = if (angle == targetAngle) 1f else 0f,
                animationSpec = tween(durationMillis = if (angle == targetAngle) 200 else 0),
                label = "status"
            )
            StatusInfo(phonePosition, targetAngle, statusAlpha, palette.text)

            // Кнопка подключения — правый нижний угол, видна только если не подключено
            if (connectionState != CadenceBleManager.ConnectionState.CONNECTED) {
                val buttonText = when (connectionState) {
                    CadenceBleManager.ConnectionState.SCANNING -> "Поиск..."
                    CadenceBleManager.ConnectionState.CONNECTING -> "Подключение..."
                    else -> "Подключить"
                }

                // Кнопка остаётся в правом нижнем углу с точки зрения пользователя
                val corner = when (phonePosition) {
                    90 -> Alignment.TopEnd
                    180 -> Alignment.TopStart
                    270 -> Alignment.BottomStart
                    else -> Alignment.BottomEnd
                }
                val atStart = phonePosition == 180 || phonePosition == 270
                val atTop = phonePosition == 90 || phonePosition == 180

                Button(
                    onClick = { onRequestConnect() },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.button),
                    modifier = Modifier
                        .align(corner)
                        .padding(24.dp)
                        .graphicsLayer {
                            rotationZ = angle
                            // Сдвиг, чтобы повёрнутая кнопка не вылезала за край
                            val shift = (size.width - size.height) / 2f *
                                abs(sin(Math.toRadians(angle.toDouble()))).toFloat()
                            translationX = if (atStart) -shift else shift
                            translationY = if (atTop) shift else -shift
                        }
                ) {
                    Text(text = buttonText, color = palette.text)
                }
            }
        }
    }
}

// Своя строка с часами и зарядом вместо системной: системную нельзя переставить
// без поворота всего экрана. Во время поворота скрыта, потом появляется сверху
@Composable
private fun BoxScope.StatusInfo(phonePosition: Int, angle: Float, visibility: Float, color: Color) {
    val context = LocalContext.current
    var time by remember { mutableStateOf("") }
    var battery by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        val batteryManager =
            context.getSystemService(android.content.Context.BATTERY_SERVICE) as BatteryManager
        while (true) {
            time = DateFormat.getTimeFormat(context).format(java.util.Date())
            battery = "${batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)}%"
            delay(1000L)
        }
    }

    // Углы экрана телефона, которые сейчас для пользователя верхний левый и верхний правый
    val (left, right) = when (phonePosition) {
        90 -> Alignment.BottomStart to Alignment.TopStart
        180 -> Alignment.BottomEnd to Alignment.BottomStart
        270 -> Alignment.TopEnd to Alignment.BottomEnd
        else -> Alignment.TopStart to Alignment.TopEnd
    }

    listOf(time to left, battery to right).forEach { (text, corner) ->
        val atStart = corner == Alignment.TopStart || corner == Alignment.BottomStart
        val atTop = corner == Alignment.TopStart || corner == Alignment.TopEnd
        Text(
            text = text,
            color = color,
            fontSize = 14.sp,
            modifier = Modifier
                .align(corner)
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .graphicsLayer {
                    alpha = visibility
                    rotationZ = angle
                    val shift = (size.width - size.height) / 2f *
                        abs(sin(Math.toRadians(angle.toDouble()))).toFloat()
                    translationX = if (atStart) -shift else shift
                    translationY = if (atTop) shift else -shift
                }
        )
    }
}
