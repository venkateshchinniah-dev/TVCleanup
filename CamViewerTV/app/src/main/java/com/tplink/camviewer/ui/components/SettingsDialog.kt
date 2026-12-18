package com.tplink.camviewer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tplink.camviewer.data.model.CameraConfig
import com.tplink.camviewer.ui.theme.AccentAmber
import com.tplink.camviewer.ui.theme.AccentCyan
import com.tplink.camviewer.ui.theme.SurfaceCard
import com.tplink.camviewer.ui.theme.SurfaceDark
import com.tplink.camviewer.ui.theme.TextMuted
import com.tplink.camviewer.ui.theme.TextPrimary
import com.tplink.camviewer.ui.theme.TextSecondary

@Composable
fun SettingsDialog(
    camera: CameraConfig,
    onSave: (CameraConfig) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(camera.name) }
    var ipAddress by remember { mutableStateOf(camera.ipAddress) }
    var rtspPort by remember { mutableStateOf(camera.rtspPort.toString()) }
    var stream1Path by remember { mutableStateOf(camera.stream1Path) }
    var stream2Path by remember { mutableStateOf(camera.stream2Path) }
    var username by remember { mutableStateOf(camera.username) }
    var password by remember { mutableStateOf(camera.password) }
    var showPassword by remember { mutableStateOf(false) }
    var forceTcp by remember { mutableStateOf(camera.forceTcp) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.85f)),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(720.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(SurfaceDark)
                .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(20.dp))
                .padding(28.dp)
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Camera Configuration",
                            color = TextPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "TP-Link Tapo RTSP / ONVIF Setup",
                            color = TextMuted,
                            fontSize = 13.sp
                        )
                    }

                    TvButton(
                        text = "Tapo Preset",
                        icon = Icons.Default.Restore,
                        onClick = {
                            rtspPort = "554"
                            stream1Path = "/stream1"
                            stream2Path = "/stream2"
                            forceTcp = true
                        }
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Helpful reminder banner about Tapo Camera Account
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(SurfaceCard)
                        .padding(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = AccentCyan,
                            modifier = Modifier.padding(end = 10.dp)
                        )
                        Text(
                            text = "Note: Use the local Camera Account created in Tapo App (Settings -> Advanced -> Camera Account), not your cloud email.",
                            color = TextSecondary,
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                TvTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = "Camera Name",
                    placeholder = "e.g. Living Room (Tapo C200)"
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(modifier = Modifier.weight(2f)) {
                        TvTextField(
                            value = ipAddress,
                            onValueChange = { ipAddress = it },
                            label = "IP Address",
                            placeholder = "192.168.1.11",
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        TvTextField(
                            value = rtspPort,
                            onValueChange = { rtspPort = it },
                            label = "Port",
                            placeholder = "554",
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(modifier = Modifier.weight(1f)) {
                        TvTextField(
                            value = stream1Path,
                            onValueChange = { stream1Path = it },
                            label = "HD Stream",
                            placeholder = "/stream1"
                        )
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        TvTextField(
                            value = stream2Path,
                            onValueChange = { stream2Path = it },
                            label = "SD Stream",
                            placeholder = "/stream2"
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(modifier = Modifier.weight(1f)) {
                        TvTextField(
                            value = username,
                            onValueChange = { username = it },
                            label = "Username",
                            placeholder = "Camera Username or Email"
                        )
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        TvTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = "Password",
                            placeholder = "Camera Password",
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TvButton(
                        text = if (showPassword) "Hide Password" else "Show Password",
                        icon = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        onClick = { showPassword = !showPassword }
                    )

                    TvButton(
                        text = if (forceTcp) "Transport: TCP (Stable)" else "Transport: UDP",
                        onClick = { forceTcp = !forceTcp }
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TvButton(
                        text = "Cancel",
                        icon = Icons.Default.Close,
                        onClick = onDismiss
                    )

                    Spacer(modifier = Modifier.width(16.dp))

                    TvButton(
                        text = "Save & Connect",
                        icon = Icons.Default.Check,
                        isPrimary = true,
                        onClick = {
                            val port = rtspPort.trim().toIntOrNull() ?: 554
                            val updated = camera.copy(
                                name = name.trim().ifBlank { "Tapo Camera" },
                                ipAddress = ipAddress.trim(),
                                rtspPort = port,
                                stream1Path = stream1Path.trim(),
                                stream2Path = stream2Path.trim(),
                                username = username.trim(),
                                password = password.trim(),
                                forceTcp = forceTcp
                            )
                            onSave(updated)
                        }
                    )
                }
            }
        }
    }
}
