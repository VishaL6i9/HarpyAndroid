package com.vishal.harpy.ui.screens.network.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vishal.harpy.core.shizuku.ShizukuState
import com.vishal.harpy.core.utils.PrivilegeEngine

@Composable
fun ShizukuModeBanner(
    isRooted: Boolean,
    privilegeEngine: PrivilegeEngine,
    shizukuState: ShizukuState,
    shizukuError: String?,
    onGrantPermissionClick: () -> Unit,
    onRefreshClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Hide when Root Wrapper is forced, or in Auto mode on a rooted device (root stays primary)
    if (privilegeEngine == PrivilegeEngine.ROOT_WRAPPER) return
    if (privilegeEngine == PrivilegeEngine.AUTO && isRooted) return

    val (icon, title, body, containerColor, contentColor) = when (shizukuState) {
        ShizukuState.READY -> BannerVisuals(
            icon = Icons.Default.Security,
            title = "Shizuku Mode (Discovery Only)",
            body = "Full MAC scanning and vendor lookup are active. Blocking and spoofing require root access.",
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
        )
        ShizukuState.PERMISSION_REQUIRED -> BannerVisuals(
            icon = Icons.Default.Info,
            title = "Shizuku Permission Required",
            body = "Grant Shizuku permission to enable full ARP table scanning without root.",
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
        )
        ShizukuState.ERROR -> BannerVisuals(
            icon = Icons.Default.Warning,
            title = "Shizuku Error",
            body = shizukuError ?: "Failed to connect to Shizuku. On Android 16/17, ensure Shizuku v13.6.0+ is running.",
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer
        )
        ShizukuState.UNAVAILABLE -> {
            if (privilegeEngine != PrivilegeEngine.SHIZUKU) return
            BannerVisuals(
                icon = Icons.Default.Info,
                title = "Shizuku Not Running",
                body = "Shizuku engine is selected. Start Shizuku (v13.6.0+ recommended on Android 16/17) or switch to Auto / Root Wrapper in Settings.",
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = contentColor
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(imageVector = icon, contentDescription = null)
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall
            )
            if (shizukuState == ShizukuState.PERMISSION_REQUIRED) {
                TextButton(
                    onClick = onGrantPermissionClick,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("Grant Shizuku Permission")
                }
            } else if (shizukuState == ShizukuState.ERROR) {
                TextButton(
                    onClick = onRefreshClick,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("Retry")
                }
            }
        }
    }
}

private data class BannerVisuals(
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val title: String,
    val body: String,
    val containerColor: androidx.compose.ui.graphics.Color,
    val contentColor: androidx.compose.ui.graphics.Color
)
