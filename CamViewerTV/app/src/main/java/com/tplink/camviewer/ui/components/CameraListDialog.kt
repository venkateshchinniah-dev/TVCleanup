package com.tplink.camviewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tplink.camviewer.data.discovery.CameraScanner
import com.tplink.camviewer.data.discovery.DiscoveredCamera
import com.tplink.camviewer.data.model.CameraConfig
import com.tplink.camviewer.ui.theme.AccentCyan
import com.tplink.camviewer.ui.theme.AccentGreen
import com.tplink.camviewer.ui.theme.AccentRed
import com.tplink.camviewer.ui.theme.FocusBorder
import com.tplink.camviewer.ui.theme.SurfaceCard
import com.tplink.camviewer.ui.theme.SurfaceCardFocused
import com.tplink.camviewer.ui.theme.SurfaceDark
import com.tplink.camviewer.ui.theme.TextMuted
import com.tplink.camviewer.ui.theme.TextPrimary
import com.tplink.camviewer.ui.theme.TextSecondary
import kotlinx.coroutines.launch

@Composable
fun CameraListDialog(
    cameras: List<CameraConfig>,
    activeCameraId: String?,
    onSelectCamera: (CameraConfig) -> Unit,
    onAddNewCamera: () -> Unit,
    onEditCamera: (CameraConfig) -> Unit,
    onDeleteCamera: (CameraConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isScanning by remember { mutableStateOf(false) }
    val discoveredList = remember { mutableStateListOf<DiscoveredCamera>() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.85f)),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(720.dp)
                .height(480.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(SurfaceDark)
                .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(20.dp))
                .padding(24.dp)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Configured Cameras",
                            color = TextPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${cameras.size} camera(s) registered",
                            color = TextMuted,
                            fontSize = 13.sp
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TvButton(
                            text = if (isScanning) "Scanning..." else "Scan LAN",
                            icon = Icons.Default.Search,
                            enabled = !isScanning,
                            onClick = {
                                isScanning = true
                                discoveredList.clear()
                                scope.launch {
                                    val scanner = CameraScanner(context)
                                    val results = scanner.scanLocalSubnet { found ->
                                        if (!discoveredList.any { it.ipAddress == found.ipAddress }) {
                                            discoveredList.add(found)
                                        }
                                    }
                                    isScanning = false
                                }
                            }
                        )

                        TvButton(
                            text = "Add Camera",
                            icon = Icons.Default.Add,
                            isPrimary = true,
                            onClick = onAddNewCamera
                        )

                        TvButton(
                            text = "Close",
                            icon = Icons.Default.Close,
                            onClick = onDismiss
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Discovered cameras banner
                if (isScanning || discoveredList.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(SurfaceCard)
                            .padding(12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isScanning) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = AccentCyan
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "Scanning Wi-Fi / LAN for RTSP cameras...",
                                    color = TextSecondary,
                                    fontSize = 13.sp
                                )
                            } else {
                                Text(
                                    text = "Found ${discoveredList.size} device(s) on local network: ",
                                    color = AccentGreen,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                discoveredList.forEach { dev ->
                                    Spacer(modifier = Modifier.width(8.dp))
                                    TvButton(
                                        text = "+ ${dev.ipAddress}",
                                        onClick = {
                                            val newCam = CameraConfig(
                                                name = "Tapo Camera (${dev.ipAddress})",
                                                ipAddress = dev.ipAddress,
                                                rtspPort = 554,
                                                stream1Path = "/stream1",
                                                stream2Path = "/stream2",
                                                forceTcp = true
                                            )
                                            onEditCamera(newCam)
                                        }
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }

                // Cameras List
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(cameras) { camera ->
                        val isActive = camera.id == activeCameraId
                        val interactionSource = remember { MutableInteractionSource() }
                        val isFocused by interactionSource.collectIsFocusedAsState()

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isFocused) SurfaceCardFocused else SurfaceCard)
                                .border(
                                    BorderStroke(
                                        if (isFocused) 2.dp else if (isActive) 1.dp else 0.dp,
                                        if (isFocused) FocusBorder else if (isActive) AccentGreen else Color.Transparent
                                    ),
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = null,
                                    onClick = { onSelectCamera(camera) }
                                )
                                .focusable(interactionSource = interactionSource)
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.Videocam,
                                        contentDescription = null,
                                        tint = if (isActive) AccentGreen else AccentCyan,
                                        modifier = Modifier.size(24.dp)
                                    )

                                    Spacer(modifier = Modifier.width(14.dp))

                                    Column {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = camera.name,
                                                color = TextPrimary,
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            if (isActive) {
                                                Spacer(modifier = Modifier.width(10.dp))
                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(6.dp))
                                                        .background(AccentGreen.copy(alpha = 0.2f))
                                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                                ) {
                                                    Text(
                                                        text = "ACTIVE",
                                                        color = AccentGreen,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                        }

                                        Text(
                                            text = "${camera.ipAddress}:${camera.rtspPort} • ${camera.stream1Path} (HD) / ${camera.stream2Path} (SD)",
                                            color = TextMuted,
                                            fontSize = 13.sp
                                        )
                                    }
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TvButton(
                                        text = "Edit",
                                        icon = Icons.Default.Edit,
                                        onClick = { onEditCamera(camera) }
                                    )

                                    if (cameras.size > 1) {
                                        TvButton(
                                            text = "Delete",
                                            icon = Icons.Default.Delete,
                                            onClick = { onDeleteCamera(camera) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
