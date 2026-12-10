package com.wavetv.iptv.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.wavetv.iptv.network.StreamMirrorResolver
import com.wavetv.iptv.ui.theme.TvFocusableSurface
import com.wavetv.iptv.ui.theme.WaveColors

/**
 * Dialog for configuring the user's Xtream/IPTV server host, username & password
 * for the bundled curated lineup.
 */
@Composable
fun CuratedAccountDialog(
    initialHost: String,
    initialUsername: String,
    hasCustomOverride: Boolean,
    onSave: (host: String, username: String, password: String) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    onOpenPhoneQr: (() -> Unit)? = null
) {
    var host by remember(initialHost) {
        mutableStateOf(initialHost)
    }
    var username by remember(initialUsername) { mutableStateOf(initialUsername) }
    var password by remember { mutableStateOf("") }
    var formError by remember { mutableStateOf<String?>(null) }
    var confirmSignOut by remember { mutableStateOf(false) }
    if (confirmSignOut) {
        ConfirmDialog(
            title = "Sign Out?",
            message = "Your saved IPTV username & password will be removed from this device. You'll need to enter them again to watch Live TV.",
            confirmLabel = "Sign Out",
            onConfirm = onReset,
            onDismiss = { confirmSignOut = false }
        )
        return
    }

    val presetHosts = remember { StreamMirrorResolver.CURATED_PRESET_HOSTS }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = WaveColors.BgElevated,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 560.dp)
        ) {
            DialogInitialFocus()
            Column(
                modifier = Modifier
                    .padding(24.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Curated Playlist Stream Account",
                    color = WaveColors.TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = "Enter your IPTV server host, username & password to watch Live TV (or tap Phone QR to type from your phone).",
                    color = WaveColors.TextSecondary,
                    fontSize = 12.sp
                )

                if (presetHosts.isNotEmpty()) {
                    Text(
                        text = "Server Presets:",
                        color = WaveColors.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(presetHosts) { preset ->
                            val selected = host.trim().equals(preset, ignoreCase = true)
                            TvFocusableSurface(
                                onClick = {
                                    host = preset
                                    formError = null
                                },
                                shape = RoundedCornerShape(999.dp),
                                normalColor = WaveColors.BgCard,
                                focusedColor = Color(0xFF3C3C44),
                                selected = selected,
                                selectedColor = Color.White
                            ) { isFocused ->
                                Text(
                                    text = preset,
                                    color = when {
                                        selected -> WaveColors.BgPrimary
                                        isFocused -> Color.White
                                        else -> WaveColors.TextPrimary
                                    },
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                }

                val tfColors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color.White,
                    unfocusedBorderColor = WaveColors.BorderSubtle,
                    focusedTextColor = WaveColors.TextPrimary,
                    unfocusedTextColor = WaveColors.TextPrimary,
                    focusedContainerColor = WaveColors.BgCard,
                    unfocusedContainerColor = WaveColors.BgCard
                )

                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it; formError = null },
                    label = { Text("Server Host or URL * (e.g. provider.example.com)") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri, imeAction = androidx.compose.ui.text.input.ImeAction.Next, autoCorrectEnabled = false),
                    singleLine = true,
                    colors = tfColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it; formError = null },
                    label = { Text("Username *") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Ascii, imeAction = androidx.compose.ui.text.input.ImeAction.Next, autoCorrectEnabled = false),
                    singleLine = true,
                    colors = tfColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; formError = null },
                    label = { Text("Password *") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, imeAction = androidx.compose.ui.text.input.ImeAction.Done, autoCorrectEnabled = false),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    colors = tfColors,
                    modifier = Modifier.fillMaxWidth()
                )

                formError?.let { err ->
                    Text(text = err, color = Color(0xFFFF8C94), fontSize = 13.sp)
                }

                if (onOpenPhoneQr != null) {
                    TvFocusableSurface(
                        onClick = onOpenPhoneQr,
                        shape = RoundedCornerShape(999.dp),
                        normalColor = WaveColors.BgCard,
                        focusedColor = Color.White,
                        modifier = Modifier.fillMaxWidth()
                    ) { isFocused ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.QrCode2,
                                contentDescription = null,
                                tint = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Use Phone QR Instead",
                                color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TvFocusableSurface(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(999.dp),
                        normalColor = WaveColors.BgCard,
                        focusedColor = Color.White,
                        modifier = Modifier.weight(1f)
                    ) { isFocused ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Cancel",
                                color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    if (hasCustomOverride) {
                        TvFocusableSurface(
                            onClick = { confirmSignOut = true },
                            shape = RoundedCornerShape(999.dp),
                            normalColor = Color(0xFF3B171C),
                            focusedColor = Color.White,
                            modifier = Modifier.weight(1f)
                        ) { isFocused ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Sign Out",
                                    color = if (isFocused) WaveColors.BgPrimary else Color(0xFFFF8C94),
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    TvFocusableSurface(
                        onClick = {
                            val cleanHost = StreamMirrorResolver.normalizeHostInput(host)
                            val cleanUser = username.trim()
                            val cleanPass = password.trim()
                            if (cleanHost.isEmpty() || cleanUser.isEmpty() || cleanPass.isEmpty()) {
                                formError = "Please enter Server Host, Username, and Password"
                            } else {
                                onSave(host.trim(), cleanUser, cleanPass)
                            }
                        },
                        shape = RoundedCornerShape(999.dp),
                        normalColor = WaveColors.AccentRed,
                        focusedColor = Color.White,
                        modifier = Modifier.weight(1.3f)
                    ) { isFocused ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Verify & Save",
                                color = if (isFocused) WaveColors.BgPrimary else Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Prompt shown if the user selects a channel on a fresh install before entering IPTV credentials.
 */
@Composable
fun AccountRequiredDialog(
    onEnterAccount: () -> Unit,
    onOpenPhoneQr: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = WaveColors.BgElevated,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 520.dp)
        ) {
            DialogInitialFocus()
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VpnKey,
                        contentDescription = null,
                        tint = Color(0xFFFFB74D),
                        modifier = Modifier.size(26.dp)
                    )
                    Text(
                        text = "Enter Your IPTV Login",
                        color = WaveColors.TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
                Text(
                    text = "Enter your IPTV provider Server Host, Username & Password to stream the curated channel lineup, or add your own custom playlist in Settings.",
                    color = WaveColors.TextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TvFocusableSurface(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(999.dp),
                        normalColor = WaveColors.BgCard,
                        focusedColor = Color.White,
                        modifier = Modifier.weight(0.9f)
                    ) { isFocused ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Cancel",
                                color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    TvFocusableSurface(
                        onClick = onOpenPhoneQr,
                        shape = RoundedCornerShape(999.dp),
                        normalColor = WaveColors.BgCard,
                        focusedColor = Color.White,
                        modifier = Modifier.weight(1.1f)
                    ) { isFocused ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Scan Phone QR",
                                color = if (isFocused) WaveColors.BgPrimary else WaveColors.TextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    TvFocusableSurface(
                        onClick = onEnterAccount,
                        shape = RoundedCornerShape(999.dp),
                        normalColor = WaveColors.AccentRed,
                        focusedColor = Color.White,
                        modifier = Modifier.weight(1.4f)
                    ) { isFocused ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Enter Username & Password",
                                color = if (isFocused) WaveColors.BgPrimary else Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }
        }
    }
}
