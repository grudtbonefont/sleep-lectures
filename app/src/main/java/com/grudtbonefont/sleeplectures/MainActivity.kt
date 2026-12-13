package com.grudtbonefont.sleeplectures

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { AppTheme { AppRoot() } }
    }
}

enum class Tab(val title: String) { Library("Библиотека"), Queue("Очередь"), Player("Плеер") }

@SuppressLint("BatteryLife")
@Composable
fun AppRoot(vm: MainViewModel = viewModel()) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var tab by rememberSaveable { mutableStateOf(Tab.Library) }
    var showNoise by remember { mutableStateOf(false) }
    val noise by vm.noise.collectAsState()

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    val pm = ctx.getSystemService(android.content.Context.POWER_SERVICE) as PowerManager
    var showBattery by remember {
        mutableStateOf(!vm.prefs.batteryAsked && !pm.isIgnoringBatteryOptimizations(ctx.packageName))
    }

    Surface(color = C.Bg, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            // Верхняя панель
            Row(
                Modifier.fillMaxWidth().height(56.dp).background(C.Surface).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Filled.Bedtime, null, tint = C.Text, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text("Лекции во сне", color = C.Text, fontSize = 19.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                SharpButton(
                    text = if (noise.on) "Шум: вкл" else "Шум",
                    icon = Icons.Filled.GraphicEq,
                    onClick = { showNoise = true },
                    filled = noise.on,
                    height = 38,
                )
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                if (maxWidth >= 840.dp) {
                    // Планшет: слева библиотека/очередь, справа плеер
                    var leftTab by rememberSaveable { mutableStateOf(Tab.Library) }
                    Row(Modifier.fillMaxSize()) {
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            Row(Modifier.fillMaxWidth()) {
                                TabButton(Tab.Library, Icons.Filled.LibraryBooks, leftTab == Tab.Library, Modifier.weight(1f)) { leftTab = Tab.Library }
                                TabButton(Tab.Queue, Icons.Filled.QueueMusic, leftTab == Tab.Queue, Modifier.weight(1f)) { leftTab = Tab.Queue }
                            }
                            Box(Modifier.weight(1f)) {
                                if (leftTab == Tab.Library) LibraryScreen(vm) else QueueScreen(vm)
                            }
                        }
                        Box(Modifier.width(1.dp).fillMaxHeight().background(C.Border))
                        Box(Modifier.weight(1.2f).fillMaxHeight()) { PlayerScreen(vm) }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) {
                            when (tab) {
                                Tab.Library -> LibraryScreen(vm)
                                Tab.Queue -> QueueScreen(vm)
                                Tab.Player -> PlayerScreen(vm)
                            }
                        }
                        if (tab != Tab.Player) MiniPlayer(vm) { tab = Tab.Player }
                        Row(Modifier.fillMaxWidth().background(C.Surface)) {
                            TabButton(Tab.Library, Icons.Filled.LibraryBooks, tab == Tab.Library, Modifier.weight(1f)) { tab = Tab.Library }
                            TabButton(Tab.Queue, Icons.Filled.QueueMusic, tab == Tab.Queue, Modifier.weight(1f)) { tab = Tab.Queue }
                            TabButton(Tab.Player, Icons.Filled.PlayCircle, tab == Tab.Player, Modifier.weight(1f)) { tab = Tab.Player }
                        }
                    }
                }
            }
        }
    }

    if (showNoise) NoiseDialog(vm) { showNoise = false }
    if (showBattery) {
        AlertDialog(
            onDismissRequest = { showBattery = false; vm.prefs.batteryAsked = true },
            shape = RectangleShape,
            containerColor = C.Surface,
            title = { Text("Работа в фоне", color = C.Text) },
            text = {
                Text(
                    "Чтобы лекции не останавливались ночью при выключенном экране, разрешите приложению работать без ограничений батареи.\n\n" +
                            "На Xiaomi/Redmi/POCO также включите «Автозапуск» и в «Контроле активности» выберите «Нет ограничений».",
                    color = C.TextDim
                )
            },
            confirmButton = {
                SharpButton("Разрешить", Icons.Filled.BatteryChargingFull, {
                    showBattery = false
                    vm.prefs.batteryAsked = true
                    runCatching {
                        ctx.startActivity(
                            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName))
                        )
                    }
                }, filled = true)
            },
            dismissButton = {
                SharpButton("Позже", null, { showBattery = false; vm.prefs.batteryAsked = true })
            }
        )
    }
}

@Composable
fun TabButton(tab: Tab, icon: ImageVector, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .height(58.dp)
            .background(if (selected) C.Surface2 else C.Surface)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().height(2.dp).background(if (selected) C.Accent else C.Surface))
        Spacer(Modifier.height(6.dp))
        Icon(icon, null, tint = if (selected) C.Accent else C.TextDim, modifier = Modifier.size(22.dp))
        Text(tab.title, color = if (selected) C.Accent else C.TextDim, fontSize = 12.sp)
    }
}

@Composable
fun MiniPlayer(vm: MainViewModel, onOpen: () -> Unit) {
    val p by vm.player.collectAsState()
    val key = p.currentKey ?: return
    Row(
        Modifier.fillMaxWidth().height(56.dp).background(C.Surface2).clickable(onClick = onOpen).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(vm.titleOf(key), color = C.Text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(formatTime(p.positionMs) + " / " + formatTime(p.durationMs), color = C.TextDim, fontSize = 12.sp)
        }
        SharpIconButton(if (p.active) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Пауза/воспроизведение", { vm.playPause() })
        SharpIconButton(Icons.Filled.Stop, "Стоп", { vm.stop() })
    }
}

@Composable
fun NoiseDialog(vm: MainViewModel, onClose: () -> Unit) {
    val n by vm.noise.collectAsState()
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier.widthIn(max = 420.dp).fillMaxWidth().background(C.Surface).border(1.dp, C.Border).padding(18.dp)
        ) {
            Text("Фоновый шум", color = C.Text, fontSize = 19.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            Text("Играет отдельно от лекций, можно включить в любой момент.", color = C.TextDim, fontSize = 13.sp)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SharpButton("Включить", Icons.Filled.PlayArrow, { vm.setNoiseOn(true) }, Modifier.weight(1f), filled = n.on)
                SharpButton("Выключить", Icons.Filled.Stop, { vm.setNoiseOn(false) }, Modifier.weight(1f), filled = !n.on)
            }
            Spacer(Modifier.height(14.dp))
            SectionTitle("Звук")
            Spacer(Modifier.height(6.dp))
            AppPrefs.NOISE_TYPES.forEach { t ->
                val sel = n.type == t
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 3.dp).height(44.dp)
                        .background(if (sel) C.Surface2 else C.Bg)
                        .border(1.dp, if (sel) C.Accent else C.Border)
                        .clickable { vm.setNoiseType(t) }.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(if (sel) Icons.Filled.RadioButtonChecked else Icons.Filled.RadioButtonUnchecked, null,
                        tint = if (sel) C.Accent else C.TextDim, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(AppPrefs.noiseName(t), color = C.Text, fontSize = 15.sp)
                }
            }
            Spacer(Modifier.height(14.dp))
            SectionTitle("Громкость шума: " + Math.round(n.volume * 100) + "%")
            SharpSlider(n.volume, { vm.setNoiseVolume(it) })
            Spacer(Modifier.height(10.dp))
            SharpButton("Готово", Icons.Filled.Check, onClose, Modifier.fillMaxWidth())
        }
    }
}
