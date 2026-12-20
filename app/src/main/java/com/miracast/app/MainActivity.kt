package com.miracast.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = colors) {
                Surface(Modifier.fillMaxSize()) { MiracastApp(vm) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiracastApp(vm: MainViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    var tab by remember { mutableIntStateOf(0) }

    Scaffold(topBar = { TopAppBar(title = { Text("Miracast") }) }) { padding ->
        Column(Modifier.padding(padding)) {
            TabRow(selectedTabIndex = tab) {
                Tab(
                    selected = tab == 0,
                    onClick = { tab = 0; Sound.play(Sound.Kind.TAP) },
                    text = { Text("Mirror screen") }
                )
                Tab(
                    selected = tab == 1,
                    onClick = { tab = 1; Sound.play(Sound.Kind.TAP) },
                    text = { Text("Cast media") }
                )
            }
            if (tab == 0) MirrorTab() else MediaTab(vm, state)
        }
    }
}

@Composable
fun MirrorTab() {
    val context = LocalContext.current
    var error by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier.fillMaxWidth().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Mirror your phone screen", style = MaterialTheme.typography.titleLarge)
        Text(
            "Connect your phone and TV to the same Wi-Fi and turn on screen mirroring " +
                "(Miracast / Screen Share) on the TV. Then open your phone's cast screen " +
                "and pick your TV."
        )
        Button(onClick = {
            Sound.play(Sound.Kind.TAP)
            error = if (openCastSettings(context)) null else
                "Couldn't open cast settings. Try Smart View, Cast or Screen Cast in your quick settings panel."
        }) { Text("Open screen cast") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
fun MediaTab(vm: MainViewModel, state: UiState) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.pick(uri)
    }
    val hasTv = state.selected != null

    Column(
        Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(state.status, style = MaterialTheme.typography.bodyLarge)
        Button(onClick = { vm.scan() }, enabled = !state.scanning) {
            Text(if (state.scanning) "Scanning..." else "Scan for TVs")
        }
        LazyColumn(Modifier.heightIn(max = 220.dp)) {
            items(state.devices) { device ->
                ListItem(
                    headlineContent = { Text(device.name) },
                    trailingContent = { if (device == state.selected) Text("Selected") },
                    modifier = Modifier.clickable { vm.select(device) }
                )
            }
        }
        OutlinedButton(
            onClick = {
                Sound.play(Sound.Kind.TAP)
                picker.launch(arrayOf("video/*", "image/*", "audio/*"))
            }
        ) { Text(state.mediaName ?: "Choose photo, video or music") }
        Button(onClick = { vm.cast() }, enabled = hasTv && state.mediaName != null) {
            Text("Cast to TV")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.pause() }, enabled = hasTv) { Text("Pause") }
            OutlinedButton(onClick = { vm.resume() }, enabled = hasTv) { Text("Play") }
            OutlinedButton(onClick = { vm.stop() }, enabled = hasTv) { Text("Stop") }
        }
    }
}

private fun openCastSettings(context: Context): Boolean {
    val intents = listOf(
        Intent("android.settings.CAST_SETTINGS"),
        Intent(Settings.ACTION_WIRELESS_SETTINGS)
    )
    for (intent in intents) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return true
        } catch (_: Exception) {
            // try the next option
        }
    }
    return false
}
