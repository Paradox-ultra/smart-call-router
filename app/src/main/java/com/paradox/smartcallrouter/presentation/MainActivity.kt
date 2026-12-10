package com.paradox.smartcallrouter.presentation

import android.Manifest
import android.app.Activity
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.paradox.smartcallrouter.R
import com.paradox.smartcallrouter.presentation.dashboard.DashboardScreen
import com.paradox.smartcallrouter.presentation.devices.DevicesScreen
import com.paradox.smartcallrouter.presentation.diagnostics.DiagnosticsScreen
import com.paradox.smartcallrouter.presentation.settings.SettingsScreen
import com.paradox.smartcallrouter.presentation.theme.SmartCallRouterTheme

enum class Tab(val label: String) { HOME("Home"), DEVICES("Devices"), SETTINGS("Settings"), DIAGNOSTICS("Diagnostics") }

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { SmartCallRouterTheme { Root(vm) } }
    }

    override fun onResume() {
        super.onResume()
        vm.onResume()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Root(vm: MainViewModel) {
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    val snackbar = remember { SnackbarHostState() }
    val message by vm.message.collectAsState()
    val pendingLink by vm.pendingLink.collectAsState()

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.onResume() }
    val requestPermissions = {
        val list = mutableListOf(Manifest.permission.BLUETOOTH_CONNECT)
        if (Build.VERSION.SDK_INT >= 33) list += Manifest.permission.POST_NOTIFICATIONS
        permissions.launch(list.toTypedArray())
    }
    val linkSheet = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        vm.linkResult(r.resultCode == Activity.RESULT_OK)
    }
    LaunchedEffect(pendingLink) {
        pendingLink?.let {
            vm.linkSheetShown()
            linkSheet.launch(IntentSenderRequest.Builder(it).build())
        }
    }
    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); vm.consumeMessage() }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text(if (tab == Tab.HOME) stringResource(R.string.app_name) else tab.label) }) },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    val icon = when (t) {
                        Tab.HOME -> Icons.Outlined.Home
                        Tab.DEVICES -> Icons.Outlined.Devices
                        Tab.SETTINGS -> Icons.Outlined.Settings
                        Tab.DIAGNOSTICS -> Icons.Outlined.BugReport
                    }
                    NavigationBarItem(
                        selected = tab == t, onClick = { tab = t },
                        icon = { Icon(icon, contentDescription = null) }, label = { Text(t.label) },
                    )
                }
            }
        },
    ) { pad ->
        val m = Modifier.padding(pad)
        when (tab) {
            Tab.HOME -> DashboardScreen(vm, m, onGrantPermissions = requestPermissions, onOpen = { tab = it })
            Tab.DEVICES -> DevicesScreen(vm, m, onGrantPermissions = requestPermissions)
            Tab.SETTINGS -> SettingsScreen(vm, m)
            Tab.DIAGNOSTICS -> DiagnosticsScreen(vm, m)
        }
    }
}
