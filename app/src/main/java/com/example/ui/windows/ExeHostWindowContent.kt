package com.example.ui.windows

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Window
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.DesktopWindow
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.WinBlue
import com.example.ui.theme.WinBorderSubtle
import com.example.ui.theme.WinCyan
import com.example.ui.theme.WinEmerald
import com.example.ui.theme.WinMicaCard
import com.example.ui.theme.WinSlateSurface
import com.example.ui.theme.WinTextPrimary
import com.example.ui.theme.WinTextSecondary

@Composable
fun ExeHostWindowContent(
    window: DesktopWindow,
    uiState: com.example.viewmodel.WinDeskUiState,
    viewModel: com.example.viewmodel.WinDeskViewModel
) {
    val key = window.targetFilePath ?: window.targetUriString ?: window.id
    val execResult = uiState.exeExecutionCache[key]

    var dismissedAlerts by remember(key) { mutableStateOf(emptySet<Int>()) }
    var openMenu by remember { mutableStateOf<String?>(null) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var actionFeedback by remember(key) { mutableStateOf<String?>(null) }
    val editFieldValues = remember(key) { mutableStateMapOf<String, String>() }

    if (execResult == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0E1626)),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = WinCyan, modifier = Modifier.size(32.dp))
                Spacer(modifier = Modifier.height(10.dp))
                Text("Dastur yuklanmoqda...", style = MaterialTheme.typography.bodyMedium, color = WinTextSecondary)
            }
        }
        return
    }

    val ver = execResult.resources.versionInfo
    val appTitle = ver.productName?.takeIf { it.isNotBlank() }
        ?: ver.fileDescription?.takeIf { it.isNotBlank() }
        ?: execResult.resources.dialogs.firstOrNull()?.title
        ?: execResult.fileName.substringBeforeLast('.')

    val iconImageBitmap = remember(execResult.resources.iconBitmap) {
        execResult.resources.iconBitmap?.asImageBitmap()
    }

    // Only render a console-style view if the binary specifically targets Console CUI
    // AND has console output without any GUI windows or dialog resources.
    val renderAsConsoleOnly = execResult.isConsoleSubsystem &&
        execResult.consoleOutput.isNotEmpty() &&
        execResult.guiAlerts.isEmpty() &&
        execResult.guiControls.isEmpty() &&
        execResult.resources.dialogs.isEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF101829))
    ) {
        // Classic Windows Application Menu Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF162035))
                .padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val menuHeaders = if (execResult.resources.menuItems.isNotEmpty()) {
                execResult.resources.menuItems.take(4)
            } else {
                listOf("Fayl", "Tahrirlash", "Ko'rinish", "Yordam")
            }

            menuHeaders.forEach { menuName ->
                Box {
                    Text(
                        text = menuName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = WinTextPrimary,
                        modifier = Modifier
                            .clickable { openMenu = menuName }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                    DropdownMenu(
                        expanded = openMenu == menuName,
                        onDismissRequest = { openMenu = null },
                        containerColor = WinSlateSurface
                    ) {
                        DropdownMenuItem(
                            text = { Text("Qayta ishga tushirish", color = WinTextPrimary) },
                            onClick = {
                                openMenu = null
                                dismissedAlerts = emptySet()
                                actionFeedback = "$appTitle qayta ishga tushirildi."
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Dastur haqida", color = WinTextPrimary) },
                            onClick = {
                                openMenu = null
                                showAboutDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Chiqish", color = WinTextSecondary) },
                            onClick = {
                                openMenu = null
                                viewModel.closeWindow(window.id)
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            Surface(
                shape = RoundedCornerShape(4.dp),
                color = WinBlue.copy(alpha = 0.28f)
            ) {
                Text(
                    text = if (execResult.is64Bit) "64-bit (x64)" else "32-bit (x86)",
                    style = MaterialTheme.typography.labelSmall,
                    color = WinCyan,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                )
            }
        }

        HorizontalDivider(color = WinBorderSubtle)

        // Application Window Body (GUI Application by default)
        if (renderAsConsoleOnly) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color(0xFF060A12))
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                execResult.consoleOutput.forEach { line ->
                    Text(
                        text = line,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 12.sp,
                        color = Color(0xFFD1FAE5)
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // App Identity Card with Real Embedded Icon & Version Info
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = WinMicaCard,
                    border = BorderStroke(1.dp, WinBorderSubtle)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFF0B1322),
                            modifier = Modifier.size(48.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (iconImageBitmap != null) {
                                    Image(
                                        bitmap = iconImageBitmap,
                                        contentDescription = appTitle,
                                        modifier = Modifier.size(36.dp)
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.Apps,
                                        contentDescription = appTitle,
                                        tint = WinCyan,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = appTitle,
                                style = MaterialTheme.typography.titleMedium,
                                color = WinTextPrimary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val subText = listOfNotNull(
                                ver.companyName?.takeIf { it.isNotBlank() },
                                ver.fileVersion?.takeIf { it.isNotBlank() }?.let { "v$it" },
                                execResult.fileName
                            ).joinToString(" • ")
                            Text(
                                text = subText,
                                style = MaterialTheme.typography.labelSmall,
                                color = WinTextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            ver.fileDescription?.takeIf { it.isNotBlank() && it != appTitle }?.let { desc ->
                                Text(
                                    text = desc,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = WinCyan,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        IconButtonCompat(
                            onClick = {
                                dismissedAlerts = emptySet()
                                actionFeedback = "Dastur oynasi yangilandi."
                            }
                        )
                    }
                }

                // Active Win32 GUI Windows / MessageBoxes produced by the .EXE
                val activeAlerts = execResult.guiAlerts.mapIndexed { idx, a -> idx to a }
                    .filter { it.first !in dismissedAlerts }

                activeAlerts.forEach { (idx, alert) ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF18243A),
                        border = BorderStroke(1.dp, WinCyan.copy(alpha = 0.5f)),
                        shadowElevation = 4.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = if (alert.isWindow) Icons.Filled.Window else Icons.Filled.Info,
                                    contentDescription = null,
                                    tint = WinCyan,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = alert.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = WinTextPrimary
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = alert.message,
                                style = MaterialTheme.typography.bodyLarge,
                                color = WinTextPrimary
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                Button(
                                    onClick = {
                                        dismissedAlerts = dismissedAlerts + idx
                                        actionFeedback = "\"${alert.title}\" tasdiqlandi (OK)."
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = WinBlue),
                                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp),
                                    modifier = Modifier.height(32.dp)
                                ) {
                                    Text("OK")
                                }
                            }
                        }
                    }
                }

                // Dynamic Win32 Child Controls from CreateWindowEx
                if (execResult.guiControls.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = WinMicaCard.copy(alpha = 0.7f),
                        border = BorderStroke(1.dp, WinBorderSubtle)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            execResult.guiControls.forEachIndexed { idx, ctrl ->
                                when (ctrl.className) {
                                    "BUTTON" -> {
                                        Button(
                                            onClick = { actionFeedback = "\"${ctrl.text}\" tugmasi bosildi." },
                                            colors = ButtonDefaults.buttonColors(containerColor = WinBlue)
                                        ) {
                                            Text(ctrl.text)
                                        }
                                    }
                                    "EDIT" -> {
                                        val k = "ctrl_$idx"
                                        OutlinedTextField(
                                            value = editFieldValues[k] ?: ctrl.text,
                                            onValueChange = { editFieldValues[k] = it },
                                            singleLine = true,
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedBorderColor = WinCyan,
                                                unfocusedBorderColor = WinBorderSubtle,
                                                focusedTextColor = WinTextPrimary,
                                                unfocusedTextColor = WinTextPrimary
                                            ),
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                    else -> {
                                        Text(
                                            text = ctrl.text,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = WinTextPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Reconstructed GUI Dialogs & Controls from PE .rsrc (RT_DIALOG) for external desktop .EXEs
                if (execResult.resources.dialogs.isNotEmpty()) {
                    execResult.resources.dialogs.forEachIndexed { dIdx, dlg ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFF151F33),
                            border = BorderStroke(1.dp, WinBorderSubtle)
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = dlg.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = WinCyan
                                )
                                HorizontalDivider(color = WinBorderSubtle.copy(alpha = 0.5f))
                                val buttons = mutableListOf<String>()
                                dlg.controlTexts.forEach { txt ->
                                    val clean = txt.replace("&", "")
                                    if (clean.length <= 24 && clean in listOf("OK", "Cancel", "Next", "Next >", "< Back", "Install", "Finish", "Close", "Apply", "Yes", "No", "Browse...", "Help")) {
                                        buttons.add(clean)
                                    } else {
                                        Text(
                                            text = clean,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = WinTextPrimary
                                        )
                                    }
                                }
                                if (buttons.isNotEmpty()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                                    ) {
                                        buttons.take(4).forEach { btnLabel ->
                                            OutlinedButton(
                                                onClick = {
                                                    if (btnLabel in listOf("Cancel", "Close")) {
                                                        viewModel.closeWindow(window.id)
                                                    } else {
                                                        actionFeedback = "\"$btnLabel\" amali bajarildi."
                                                    }
                                                },
                                                border = BorderStroke(1.dp, WinCyan.copy(alpha = 0.6f)),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                                modifier = Modifier.height(30.dp)
                                            ) {
                                                Text(btnLabel, style = MaterialTheme.typography.labelMedium, color = WinTextPrimary)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else if (activeAlerts.isEmpty() && execResult.guiControls.isEmpty()) {
                    // Clean Windows Application workspace for external GUIs without RT_DIALOG resources
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF151F33),
                        border = BorderStroke(1.dp, WinBorderSubtle),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = WinEmerald, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "$appTitle Windows muhitida ochildi",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = WinTextPrimary
                                )
                            }
                            Text(
                                text = execResult.resources.manifestDescription
                                    ?: ver.fileDescription
                                    ?: "Dastur ${if (execResult.is64Bit) "64-bit (x64)" else "32-bit (x86)"} Win32 ilova oynasi sifatida ishlamoqda.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = WinTextSecondary
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        dismissedAlerts = emptySet()
                                        actionFeedback = "$appTitle faol holatda ishlamoqda."
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = WinBlue),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.height(32.dp)
                                ) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Ishga tushirish", style = MaterialTheme.typography.labelMedium)
                                }
                                OutlinedButton(
                                    onClick = { showAboutDialog = true },
                                    border = BorderStroke(1.dp, WinBorderSubtle),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.height(32.dp)
                                ) {
                                    Text("Dastur haqida", style = MaterialTheme.typography.labelMedium, color = WinTextPrimary)
                                }
                            }
                        }
                    }
                }

                if (actionFeedback != null) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = WinEmerald.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, WinEmerald.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = actionFeedback.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = WinEmerald,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }

        // Windows Application Status Bar
        HorizontalDivider(color = WinBorderSubtle)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0A101D))
                .padding(horizontal = 12.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${execResult.runtimeStatus} • ${if (execResult.is64Bit) "x64 (64-bit)" else "x86 (32-bit)"}",
                style = MaterialTheme.typography.labelSmall,
                color = WinTextSecondary
            )
            Text(
                text = if (renderAsConsoleOnly) "Windows Konsol" else "Win32 GUI Ilova",
                style = MaterialTheme.typography.labelSmall,
                color = WinCyan
            )
        }
    }

    if (showAboutDialog) {
        AlertDialog(
            onDismissRequest = { showAboutDialog = false },
            containerColor = WinSlateSurface,
            title = { Text(appTitle, color = WinTextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Fayl: ${execResult.fileName}", color = WinTextSecondary)
                    Text("Arxitektura: ${if (execResult.is64Bit) "64-bit (PE32+)" else "32-bit (PE32)"}", color = WinTextSecondary)
                    ver.companyName?.let { Text("Ishlab chiqaruvchi: $it", color = WinTextSecondary) }
                    ver.fileVersion?.let { Text("Versiya: $it", color = WinTextSecondary) }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAboutDialog = false }) {
                    Text("Yopish", color = WinCyan)
                }
            }
        )
    }
}

@Composable
private fun IconButtonCompat(onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = Color(0xFF121C2E),
        border = BorderStroke(1.dp, WinBorderSubtle),
        modifier = Modifier
            .size(34.dp)
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Filled.Refresh,
                contentDescription = "Qayta ishga tushirish",
                tint = WinCyan,
                modifier = Modifier.size(17.dp)
            )
        }
    }
}
