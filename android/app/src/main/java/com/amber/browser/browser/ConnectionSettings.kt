package com.amber.browser.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.amber.browser.AppLanguage
import com.amber.browser.Language
import com.amber.browser.R
import com.amber.browser.appString
import com.amber.browser.data.ConnectionProfile
import com.amber.browser.data.DEFAULT_NETBIRD
import com.amber.browser.data.SettingsRepository
import com.amber.browser.data.managementOrigin

private enum class SettingsPage { MAIN, NETWORK, PRIVACY }

@Composable
internal fun ConnectionSettings(
    settings: SettingsRepository,
    downloading: Boolean,
    confirmChange: Boolean,
    dismiss: () -> Unit,
    exit: () -> Unit,
    switchNetwork: (ConnectionProfile) -> Unit,
) {
    val app = LocalContext.current.applicationContext as android.app.Application
    var page by remember { mutableStateOf(SettingsPage.MAIN) }
    var languageExpanded by remember { mutableStateOf(false) }
    var confirmingExit by remember { mutableStateOf(false) }
    val profile by settings.profile.collectAsState()
    val active = profile.tunnel.connection

    fun back() {
        when {
            confirmingExit -> confirmingExit = false
            languageExpanded -> languageExpanded = false
            page != SettingsPage.MAIN -> page = SettingsPage.MAIN
            else -> dismiss()
        }
    }
    Dialog(onDismissRequest = ::back, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
                SettingsHeader(
                    title = appString(when (page) {
                        SettingsPage.MAIN -> R.string.settings_title
                        SettingsPage.NETWORK -> R.string.edit_network
                        SettingsPage.PRIVACY -> R.string.privacy
                    }),
                    backDescription = appString(if (page == SettingsPage.MAIN) R.string.back else R.string.back_settings),
                    onBack = ::back,
                )
                when (page) {
                    SettingsPage.MAIN -> SettingsMain(
                        active = active,
                        auto = profile.auto,
                        onAuto = { settings.configure(active, !settings.autoConnect) },
                        language = AppLanguage.choice,
                        languageExpanded = languageExpanded,
                        onLanguageExpanded = { languageExpanded = it },
                        onLanguage = { AppLanguage.select(app, it) },
                        onNetwork = { languageExpanded = false; page = SettingsPage.NETWORK },
                        onPrivacy = { languageExpanded = false; page = SettingsPage.PRIVACY },
                        onExit = { confirmingExit = true },
                    )
                    SettingsPage.PRIVACY -> PrivacyPolicy()
                    SettingsPage.NETWORK -> NetworkEditor(settings, active, downloading, confirmChange, ::back, switchNetwork)
                }
            }
        }
        BackHandler(enabled = !confirmingExit, onBack = ::back)
    }
    if (confirmingExit) {
        AlertDialog(onDismissRequest = { confirmingExit = false },
            title = { Text(appString(R.string.exit_title)) },
            text = { Text(appString(R.string.exit_hint)) },
            confirmButton = {
                TextButton(onClick = exit, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(appString(R.string.exit_action), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingExit = false }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(appString(R.string.cancel))
                }
            })
    }
}

@Composable
private fun SettingsHeader(title: String, backDescription: String, onBack: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(end = 16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.padding(horizontal = 8.dp).size(48.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, backDescription)
                }
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
private fun SettingsMain(
    active: ConnectionProfile,
    auto: Boolean,
    onAuto: () -> Unit,
    language: Language,
    languageExpanded: Boolean,
    onLanguageExpanded: (Boolean) -> Unit,
    onLanguage: (Language) -> Unit,
    onNetwork: () -> Unit,
    onPrivacy: () -> Unit,
    onExit: () -> Unit,
) {
    SettingsScrollPage {
        SettingsGroup(appString(R.string.settings_connection)) {
            AmberActionRow(
                title = active.label,
                subtitle = if (active is ConnectionProfile.NetBird) active.server else appString(R.string.tailscale_managed),
                onClick = onNetwork,
                leading = { AmberActionIcon(painterResource(R.drawable.ic_network), highlighted = true) },
                trailing = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
            )
            AmberPanelDivider()
            AutoConnectRow(auto, onAuto)
        }
        SettingsGroup(appString(R.string.settings_preferences)) {
            LanguagePicker(language, languageExpanded, onLanguageExpanded, onLanguage)
            AmberPanelDivider()
            AmberActionRow(appString(R.string.privacy), onPrivacy,
                leading = { AmberActionIcon(painterResource(R.drawable.ic_privacy)) },
                trailing = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) })
        }
        Surface(onClick = onExit, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
            shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_exit), null, Modifier.size(19.dp))
                Spacer(Modifier.width(10.dp))
                Text(appString(R.string.exit_app), style = MaterialTheme.typography.titleSmall)
            }
        }
        val context = LocalContext.current
        val version = remember(context) {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        }
        Row(Modifier.align(Alignment.CenterHorizontally).padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.amber_gem), null, Modifier.size(19.dp))
            Text("Amber $version", Modifier.padding(start = 6.dp),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SettingsScrollPage(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.fillMaxHeight().widthIn(max = 680.dp).fillMaxWidth()
            .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp), content = content)
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AmberSectionTitle(title)
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(content = content)
        }
    }
}

@Composable
private fun AutoConnectRow(checked: Boolean, toggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp)
        .toggleable(value = checked, role = Role.Switch, onValueChange = { toggle() })
        .padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        AmberActionIcon(painterResource(R.drawable.ic_autoconnect))
        Text(appString(R.string.auto_connect), Modifier.weight(1f).padding(horizontal = 12.dp),
            style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun LanguagePicker(
    selected: Language,
    expanded: Boolean,
    onExpanded: (Boolean) -> Unit,
    select: (Language) -> Unit,
) {
    fun label(option: Language) = when (option) {
        Language.SYSTEM -> appString(R.string.follow_system)
        Language.ENGLISH -> "English"
        Language.CHINESE -> "简体中文"
    }
    AmberActionRow(appString(R.string.app_language), { onExpanded(!expanded) },
        subtitle = label(selected), leading = { AmberActionIcon(painterResource(R.drawable.ic_language), highlighted = expanded) },
        trailing = { Icon(Icons.Default.ArrowDropDown, null, Modifier.rotate(if (expanded) 180f else 0f),
            tint = MaterialTheme.colorScheme.onSurfaceVariant) })
    if (expanded) {
        AmberPanelDivider()
        val choices = remember { BringIntoViewRequester() }
        LaunchedEffect(choices) { choices.bringIntoView() }
        Column(Modifier.selectableGroup().bringIntoViewRequester(choices)) {
            Language.entries.forEach { option ->
                val checked = option == selected
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    .selectable(selected = checked, role = Role.RadioButton, onClick = {
                        select(option)
                        onExpanded(false)
                    }).padding(start = 62.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label(option), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                        color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    RadioButton(selected = checked, onClick = null, modifier = Modifier.size(48.dp))
                }
            }
        }
    }
}

@Composable
private fun NetworkEditor(
    settings: SettingsRepository,
    active: ConnectionProfile,
    downloading: Boolean,
    confirmChange: Boolean,
    cancel: () -> Unit,
    switchNetwork: (ConnectionProfile) -> Unit,
) {
    val profiles = remember { settings.savedProfiles() }
    val servers = remember { profiles.mapNotNull { (it.connection as? ConnectionProfile.NetBird)?.server }.distinct() }
    var netbird by remember { mutableStateOf(active is ConnectionProfile.NetBird) }
    var server by remember { mutableStateOf((active as? ConnectionProfile.NetBird)?.server ?: servers.firstOrNull() ?: DEFAULT_NETBIRD) }
    val choice = remember(netbird, server) {
        if (netbird) managementOrigin(server)?.let { ConnectionProfile.NetBird(it) }
        else ConnectionProfile.Tailscale
    }
    val changing = choice != null && choice != active
    var menu by remember(netbird) { mutableStateOf(false) }
    var confirming by remember(choice) { mutableStateOf(false) }
    if (confirming && choice != null) {
        val target = if (choice is ConnectionProfile.NetBird) choice.server else choice.label
        AlertDialog(onDismissRequest = { confirming = false },
            title = { Text(appString(R.string.switch_title, target)) },
            text = { Text(appString(if (downloading) R.string.download_blocked else R.string.switch_hint)) },
            confirmButton = {
                TextButton(enabled = !downloading, onClick = { switchNetwork(choice) }) {
                    Text(appString(R.string.save_switch))
                }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(appString(R.string.cancel)) } })
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.fillMaxHeight().widthIn(max = 680.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)) {
                SettingsGroup(appString(R.string.network_type)) {
                    Column(Modifier.selectableGroup()) {
                        listOf("NetBird", "Tailscale").forEachIndexed { index, label ->
                            val selected = netbird == (index == 0)
                            if (index != 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                            Row(Modifier.fillMaxWidth().heightIn(min = 58.dp)
                                .selectable(selected = selected, role = Role.RadioButton,
                                    onClick = { netbird = index == 0 })
                                .padding(start = 18.dp, end = 10.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium)
                                RadioButton(selected = selected, onClick = null, modifier = Modifier.size(48.dp))
                            }
                        }
                    }
                    if (!netbird) Text(appString(R.string.tailscale_setup), Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (netbird) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AmberSectionTitle(appString(R.string.netbird_server))
                    OutlinedTextField(
                        value = server, onValueChange = { server = it.take(512) },
                        modifier = Modifier.fillMaxWidth(), singleLine = true, isError = choice == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        ),
                        supportingText = if (choice == null) ({ Text(appString(R.string.server_hint)) }) else null,
                        trailingIcon = if (servers.isEmpty()) null else ({
                            Box {
                                IconButton(onClick = { menu = true }, modifier = Modifier.size(48.dp)) {
                                    Icon(Icons.Default.ArrowDropDown, appString(R.string.saved_networks))
                                }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    servers.forEach { url ->
                                        DropdownMenuItem(text = { Text(url) }, onClick = { menu = false; server = url })
                                    }
                                }
                            }
                        }),
                    )
                    if (choice?.key?.startsWith("http://") == true) Text(appString(R.string.insecure_server),
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (changing && downloading) SettingsNotice(appString(R.string.download_blocked), error = true)
                if (changing && !separateProfiles()) SettingsNotice(appString(R.string.shared_webview))
            }
        }
        if (changing) Surface(color = MaterialTheme.colorScheme.surface) {
            Row(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = cancel, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(appString(R.string.cancel))
                }
                Button(onClick = {
                    if (confirmChange) confirming = true else choice?.let(switchNetwork)
                }, enabled = !downloading,
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp)) {
                    Text(appString(R.string.save_switch), maxLines = 2)
                }
            }
        }
    }
}

@Composable
private fun SettingsNotice(text: String, error: Boolean = false) {
    Surface(Modifier.fillMaxWidth().padding(horizontal = 4.dp), shape = RoundedCornerShape(14.dp),
        color = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
            Icon(if (error) Icons.Default.Warning else Icons.Default.Info, null, Modifier.size(20.dp),
                tint = if (error) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.primary)
            Text(text, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodySmall,
                color = if (error) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
