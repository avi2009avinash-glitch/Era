package com.example.aeroplane

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private val Blue = Color(0xFF1F4FD8)
private val Orange = Color(0xFFF97316)
private val Ground = Color(0xFFF5F7FB)

class MainActivity : ComponentActivity() {
    private val vm: ShareViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Blue, background = Ground)) {
                App(vm) { vm.reset(); finishAndRemoveTask() }
            }
        }
    }
}

private fun neededPermissions(): Array<String> {
    val list = mutableListOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
    if (Build.VERSION.SDK_INT >= 31) {
        list += Manifest.permission.BLUETOOTH_ADVERTISE
        list += Manifest.permission.BLUETOOTH_CONNECT
        list += Manifest.permission.BLUETOOTH_SCAN
    }
    if (Build.VERSION.SDK_INT >= 33) list += Manifest.permission.NEARBY_WIFI_DEVICES
    return list.toTypedArray()
}

@Composable
fun App(vm: ShareViewModel, onExit: () -> Unit) {
    var splash by rememberSaveable { mutableStateOf(true) }
    var bye by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(Ground)) {
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp)) {
            when (vm.screen) {
                Screen.HOME -> Home(vm) { bye = true }
                Screen.SEARCH -> Search(vm)
                Screen.TRANSFER -> Transfer(vm)
            }
        }
        Glow(vm.connectCount)
        if (splash) Splash { splash = false }
        if (bye) ByeBye(onExit)
    }

    BackHandler(vm.screen != Screen.HOME) { vm.reset() }

    vm.pending?.let { (_, name, code) ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("$name connect pannalaama?") },
            text = { Text("Rendu phone-layum indha code onnaa irukka paarunga: $code") },
            confirmButton = { TextButton({ vm.answer(true) }) { Text("Accept") } },
            dismissButton = { TextButton({ vm.answer(false) }) { Text("Reject") } }
        )
    }
}

@Composable
private fun Home(vm: ShareViewModel, onExit: () -> Unit) {
    var next by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.all { it }) next?.invoke()
        else vm.message = "Permission allow pannunga (Settings > Apps > Aeroplane)"
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        vm.startSending(uris)
    }
    fun withPermission(action: () -> Unit) {
        next = action
        permission.launch(neededPermissions())
    }
    fun send(type: String) = withPermission { picker.launch(arrayOf(type)) }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Aeroplane", fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(6.dp))
            Plane(28)
            Spacer(Modifier.weight(1f))
            TextButton(onExit) { Text("Exit", color = Color(0xFFB91C1C)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            BigButton("↑ Send", Blue, Color.White, Modifier.weight(1f)) { send("*/*") }
            BigButton("↓ Receive", Orange, Color.Black, Modifier.weight(1f)) { withPermission { vm.startReceiving() } }
        }
        Text("Quick pick", fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Photos" to "image/*", "Videos" to "video/*", "Files" to "*/*").forEach { (label, type) ->
                OutlinedButton({ send(type) }, Modifier.weight(1f)) { Text(label) }
            }
        }
        if (vm.message.startsWith("Permission")) Text(vm.message, color = Color(0xFFB91C1C))
        Text("Recent", fontWeight = FontWeight.SemiBold)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(vm.recent) { Card(Modifier.fillMaxWidth()) { Text(it, Modifier.padding(14.dp)) } }
        }
    }
}

@Composable
private fun BigButton(label: String, color: Color, text: Color, modifier: Modifier, onClick: () -> Unit) {
    Button(
        onClick, modifier.height(150.dp), shape = RoundedCornerShape(24.dp),
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = text)
    ) { Text(label, fontSize = 22.sp, fontWeight = FontWeight.Bold) }
}

@Composable
private fun Search(vm: ShareViewModel) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(if (vm.sending) "Send" else "Receive", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(vm.message)
        vm.devices.forEach { (id, name) ->
            Button({ vm.connect(id) }, Modifier.fillMaxWidth().height(56.dp)) { Text(name) }
        }
        Spacer(Modifier.weight(1f))
        OutlinedButton({ vm.reset() }, Modifier.fillMaxWidth()) { Text("Cancel") }
    }
}

@Composable
private fun Transfer(vm: ShareViewModel) {
    val done = vm.files.sumOf { it.done }
    val total = maxOf(vm.totalBytes, 1L)
    val fraction = (done.toFloat() / total).coerceIn(0f, 1f)
    val finished = vm.files.isNotEmpty() && vm.files.all { it.status == "Done" }
    val seconds = maxOf((SystemClock.elapsedRealtime() - vm.startedAt) / 1000.0, 0.5)
    val left = if (done > 0) ((total - done) / (done / seconds)).toLong() else null
    val mb = 1024.0 * 1024.0

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(if (finished) "Done!" else "Sharing...", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text(vm.connectedTo?.let { "Connected: $it" } ?: "Disconnected")
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Blue, contentColor = Color.White)) {
            Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${(fraction * 100).toInt()}%", fontSize = 36.sp, fontWeight = FontWeight.Bold)
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    Box(Modifier.offset(x = (maxWidth - 32.dp) * fraction).graphicsLayer { rotationZ = 90f }) {
                        Plane(32, Color.White)
                    }
                }
                LinearProgressIndicator(
                    progress = { fraction }, modifier = Modifier.fillMaxWidth(),
                    color = Color.White, trackColor = Color(0x55FFFFFF)
                )
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("%.1f MB / %.1f MB".format(done / mb, vm.totalBytes / mb))
                    Text(
                        when {
                            finished -> "0 min left"
                            left == null -> "--"
                            else -> "${left / 60} min ${left % 60} sec left"
                        }
                    )
                }
            }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(vm.files) { file ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(14.dp)) {
                        Text(file.name, Modifier.weight(1f), maxLines = 1)
                        Spacer(Modifier.width(8.dp))
                        Text(file.status)
                    }
                }
            }
        }
        OutlinedButton({ vm.reset() }, Modifier.fillMaxWidth()) { Text(if (finished) "Done" else "Cancel") }
    }
}

@Composable
private fun Plane(size: Int, color: Color = Blue) {
    Image(painterResource(R.drawable.ic_plane), null, Modifier.size(size.dp), colorFilter = ColorFilter.tint(color))
}

/** Round glow that stops at half the screen, with the whistle. */
@Composable
private fun Glow(connectCount: Int) {
    val progress = remember { Animatable(1f) }
    var played by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(connectCount) {
        if (connectCount > played) {
            played = connectCount
            playWhistle()
            progress.snapTo(0f)
            progress.animateTo(1f, tween(1300))
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        val p = progress.value
        if (p < 1f) {
            val center = center.copy(y = 140.dp.toPx())
            val radius = (size.height / 2 - center.y) * maxOf(p, 0.05f)
            val glow = Color(0xFF22C5F6)
            drawCircle(
                Brush.radialGradient(
                    0f to glow.copy(alpha = 0.15f), 0.85f to glow.copy(alpha = 0.7f), 1f to Color.Transparent,
                    center = center, radius = radius
                ),
                radius = radius, center = center, alpha = if (p > 0.7f) (1f - p) / 0.3f else 1f
            )
        }
    }
}

/** "A1 Avii" turns into an aeroplane and flies away. */
@Composable
private fun Splash(onDone: () -> Unit) {
    val t = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        t.animateTo(1f, tween(2600))
        onDone()
    }
    Box(Modifier.fillMaxSize().background(Blue), contentAlignment = Alignment.Center) {
        if (t.value < 0.5f) {
            Text(
                "A1 Avii", color = Color.White, fontSize = 52.sp, fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.graphicsLayer { alpha = (t.value * 5f).coerceAtMost(1f) }
            )
        } else {
            val fly = ((t.value - 0.75f) / 0.25f).coerceIn(0f, 1f)
            Box(Modifier.graphicsLayer {
                rotationZ = 45f
                translationX = fly * 700f
                translationY = -fly * 1100f
            }) { Plane(120, Color.White) }
        }
    }
}

@Composable
private fun ByeBye(onExit: () -> Unit) {
    val t = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        t.animateTo(1f, tween(1800))
        delay(200)
        onExit()
    }
    Column(
        Modifier.fillMaxSize().background(Blue),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Bye Bye", color = Color.White, fontSize = 52.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(24.dp))
        Box(Modifier.graphicsLayer {
            rotationZ = 60f
            translationX = (t.value - 0.5f) * 1400f
            translationY = (0.5f - t.value) * 600f
        }) { Plane(90, Color.White) }
    }
}
