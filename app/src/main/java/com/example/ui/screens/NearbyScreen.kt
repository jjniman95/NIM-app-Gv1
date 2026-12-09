package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Nfc
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.SupportAgent
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WavingHand
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.local.NimaEdition
import com.example.model.HiRequest
import com.example.model.HiRequestStatus
import com.example.model.MergeConversation
import com.example.model.NimaConstants
import com.example.model.PulseProfile
import com.example.model.UiState
import com.example.nearby.ShortRangeStatus
import com.example.ui.components.PulseAvatar
import com.example.ui.theme.ElectricViolet
import com.example.ui.theme.LocalNimaColors
import com.example.ui.theme.MergeGreen
import com.example.ui.theme.WarmCoral
import com.example.ui.theme.WarningAmber
import kotlin.math.PI
import kotlin.math.absoluteValue
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NearbyScreen(
    currentUserId: String,
    edition: NimaEdition = NimaEdition.BASIC_OFFLINE,
    shortRangeStatus: ShortRangeStatus? = null,
    onRefreshRadios: () -> Unit = {},
    myProfile: PulseProfile?,
    nearbyPulsesState: UiState<List<PulseProfile>>,
    hiRequests: List<HiRequest>,
    activeMerges: List<MergeConversation>,
    sendingHiToIds: Set<String>,
    nowMillis: Long,
    onToggleDiscoverable: (Boolean) -> Unit,
    onToggleHideFromUser: (PulseProfile, Boolean) -> Unit,
    onSendHi: (PulseProfile) -> Unit,
    onOpenMerge: (String) -> Unit,
    onOpenProfile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    @Suppress("DEPRECATION")
    val clipboardManager = LocalClipboardManager.current
    val nimaColors = LocalNimaColors.current
    val discoverable = myProfile?.discoverable == true
    val pulses = (nearbyPulsesState as? UiState.Success)?.data ?: emptyList()
    var inspectedPulse by remember { mutableStateOf<PulseProfile?>(null) }
    var showContactSheet by remember { mutableStateOf(false) }
    var emailCopied by remember { mutableStateOf(false) }

    val contactEmail = stringResource(R.string.contact_us_email)

    val shortRangePermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
        onResult = {
            onRefreshRadios()
            if (discoverable) {
                onToggleDiscoverable(true)
            }
        }
    )

    if (showContactSheet) {
        ModalBottomSheet(
            onDismissRequest = {
                showContactSheet = false
                emailCopied = false
            },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 28.dp)
                    .testTag("contact_us_sheet"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SupportAgent,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp),
                    )
                }

                Text(
                    text = stringResource(R.string.contact_us_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.contact_us_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = nimaColors.subtleText,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(max = 320.dp),
                )

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, nimaColors.cardBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Email,
                            contentDescription = null,
                            tint = nimaColors.softLavender,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = contactEmail,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                Button(
                    onClick = {
                        val intent = Intent(Intent.ACTION_SENDTO).apply {
                            data = Uri.parse("mailto:$contactEmail")
                            putExtra(Intent.EXTRA_SUBJECT, "NIM Feedback")
                        }
                        try {
                            context.startActivity(intent)
                        } catch (_: Exception) {
                            clipboardManager.setText(AnnotatedString(contactEmail))
                            emailCopied = true
                        }
                    },
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("contact_send_email_button"),
                ) {
                    Icon(Icons.Rounded.Email, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.size(8.dp))
                    Text("Send Email")
                }

                OutlinedButton(
                    onClick = {
                        clipboardManager.setText(AnnotatedString(contactEmail))
                        emailCopied = true
                    },
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, nimaColors.cardBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("contact_copy_email_button"),
                ) {
                    Icon(
                        imageVector = if (emailCopied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        tint = if (emailCopied) MergeGreen else nimaColors.softLavender,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    Text(
                        text = if (emailCopied) "Email Copied" else "Copy Email",
                        color = if (emailCopied) MergeGreen else Color.White,
                    )
                }
            }
        }
    }

    if (inspectedPulse != null) {
        val target = pulses.firstOrNull { it.userId == inspectedPulse?.userId } ?: inspectedPulse!!
        val pairKey = NimaConstants.buildPairKey(currentUserId, target.userId)
        val activeMerge = activeMerges.firstOrNull { it.pairKey == pairKey }
        val pendingOutgoing = hiRequests.any {
            it.pairKey == pairKey &&
                it.senderId == currentUserId &&
                it.parsedStatus == HiRequestStatus.PENDING &&
                it.elapsedMillis(nowMillis) < NimaConstants.HI_MISSED_AFTER_MS
        }
        val activeBan = hiRequests.firstOrNull {
            it.pairKey == pairKey &&
                it.senderId == currentUserId &&
                it.receiverId == target.userId &&
                it.banRemainingMillis(nowMillis) > 0L
        }
        val isSending = sendingHiToIds.contains(target.userId)
        val isHiddenFromTarget = myProfile?.hiddenFromUids?.contains(target.userId) == true

        val hideActionRes = when (target.gender?.trim()?.lowercase()) {
            "male", "man" -> R.string.action_hide_from_him
            "female", "woman" -> R.string.action_hide_from_her
            else -> R.string.action_hide_from_them
        }
        val hideActionLabel = stringResource(hideActionRes)

        ModalBottomSheet(
            onDismissRequest = { inspectedPulse = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 28.dp)
                    .testTag("enlarged_pulse_sheet"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PulseAvatar(
                    nickname = target.nickname,
                    avatarPreset = target.avatarPreset,
                    avatarBase64 = target.avatarBase64,
                    size = 164.dp,
                    shape = RoundedCornerShape(28.dp),
                    preferInitialBadge = target.avatarBase64 == null,
                    showPulseRing = activeMerge != null,
                    modifier = Modifier.testTag("enlarged_pulse_avatar"),
                )

                val displayTitle = if (target.age != null) {
                    "${target.nickname}, ${target.age}"
                } else {
                    target.nickname
                }
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                )

                if (!target.bio.isNullOrBlank()) {
                    Text(
                        text = target.bio,
                        style = MaterialTheme.typography.bodyMedium,
                        color = nimaColors.subtleText,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(max = 320.dp),
                    )
                }

                if (!target.vibeZone.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LocationOn,
                            contentDescription = null,
                            tint = nimaColors.subtleText,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = target.vibeZone,
                            style = MaterialTheme.typography.bodyMedium,
                            color = nimaColors.subtleText,
                        )
                    }
                }

                if (target.interests.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        target.interests.take(6).forEach { tag ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, nimaColors.cardBorder),
                            ) {
                                Text(
                                    text = tag,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                when {
                    activeMerge != null -> {
                        Button(
                            onClick = {
                                inspectedPulse = null
                                onOpenMerge(activeMerge.id)
                            },
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MergeGreen,
                                contentColor = Color.White,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("enlarged_open_merge_button"),
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(8.dp))
                            Text("Open Merge")
                        }
                    }
                    pendingOutgoing -> {
                        FilledTonalButton(
                            onClick = {},
                            enabled = false,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp),
                        ) {
                            Text("Hi Sent · Waiting for reply")
                        }
                    }
                    activeBan != null -> {
                        val remSec = ((activeBan.banRemainingMillis(nowMillis) + 999L) / 1000L).coerceAtLeast(1L)
                        FilledTonalButton(
                            onClick = {},
                            enabled = false,
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                disabledContainerColor = WarmCoral.copy(alpha = 0.16f),
                                disabledContentColor = WarmCoral,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("enlarged_banned_button"),
                        ) {
                            Text("Banned · Retry in ${remSec / 60L}m ${remSec % 60L}s")
                        }
                    }
                    else -> {
                        Button(
                            onClick = {
                                onSendHi(target)
                                inspectedPulse = null
                            },
                            enabled = !isSending,
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = Color.White,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("enlarged_send_hi_button"),
                        ) {
                            Icon(Icons.Rounded.WavingHand, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(8.dp))
                            Text(stringResource(R.string.action_send_hi))
                        }
                    }
                }

                if (isHiddenFromTarget) {
                    FilledTonalButton(
                        onClick = { onToggleHideFromUser(target, false) },
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = WarmCoral.copy(alpha = 0.18f),
                            contentColor = WarmCoral,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("enlarged_hide_toggle_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Visibility,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.size(8.dp))
                        Text("Invisible to ${target.nickname} · Tap to show")
                    }
                } else {
                    OutlinedButton(
                        onClick = { onToggleHideFromUser(target, true) },
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, WarmCoral.copy(alpha = 0.55f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = WarmCoral,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("enlarged_hide_toggle_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VisibilityOff,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.size(8.dp))
                        Text(hideActionLabel)
                    }
                }
            }
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 620.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Centered "Nearby Pulses" + fixed-height status pill so ON/OFF radar positions align identically
            item {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 52.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Nearby Pulses",
                            style = MaterialTheme.typography.headlineMedium,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                        )

                        val pillAccent = if (discoverable) MergeGreen else WarmCoral
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = pillAccent.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, pillAccent.copy(alpha = 0.65f)),
                            modifier = Modifier
                                .height(30.dp)
                                .testTag(
                                    if (discoverable) "discoverable_on_header_pill"
                                    else "discoverable_off_header_pill"
                                ),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = if (discoverable) Icons.Rounded.Radar else Icons.Rounded.VisibilityOff,
                                    contentDescription = null,
                                    tint = pillAccent,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = if (discoverable) "DISCOVERY ON · SCANNING" else "DISCOVERY OFF · INVISIBLE",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = pillAccent,
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .minimumInteractiveComponentSize()
                            .clip(CircleShape)
                            .clickable(onClick = onOpenProfile)
                            .testTag("open_profile_button"),
                        contentAlignment = Alignment.Center,
                    ) {
                        PulseAvatar(
                            nickname = myProfile?.nickname ?: "N",
                            avatarPreset = myProfile?.avatarPreset ?: "nebula",
                            avatarBase64 = myProfile?.avatarBase64,
                            size = 40.dp,
                            preferInitialBadge = myProfile?.avatarBase64 == null,
                            showPulseRing = discoverable,
                        )
                    }
                }
            }

            // Sweeping Radar aligned identically for both ON and OFF states
            item {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    NearbyRadarBoard(
                        currentUserId = currentUserId,
                        isScanning = discoverable,
                        pulses = pulses,
                        hiRequests = hiRequests,
                        activeMerges = activeMerges,
                        selectedPulseId = inspectedPulse?.userId,
                        nowMillis = nowMillis,
                        onPulseClick = { inspectedPulse = it },
                        onTurnOnDiscovery = { onToggleDiscoverable(true) },
                        modifier = Modifier
                            .widthIn(max = 370.dp)
                            .fillMaxWidth()
                            .aspectRatio(1f),
                    )
                }
            }

            // Discoverable Status & Switch Card
            item {
                val countLabel = if (pulses.size == 1) "1 Pulse nearby" else "${pulses.size} Pulses nearby"
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = if (discoverable) MaterialTheme.colorScheme.surfaceContainer else Color(0xFF24121E),
                    border = BorderStroke(
                        width = if (discoverable) 1.dp else 1.5.dp,
                        color = if (discoverable) nimaColors.cardBorder else WarmCoral.copy(alpha = 0.78f),
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("discoverable_status_card"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                                .background(
                                    if (discoverable) MaterialTheme.colorScheme.primaryContainer
                                    else WarmCoral.copy(alpha = 0.22f)
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (discoverable) Icons.Rounded.Radar else Icons.Rounded.VisibilityOff,
                                contentDescription = null,
                                tint = if (discoverable) MaterialTheme.colorScheme.primary else WarmCoral,
                                modifier = Modifier.size(24.dp),
                            )
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = if (discoverable) countLabel else "Discovery is OFF",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (discoverable) Color.White else WarmCoral,
                                )
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = if (discoverable) MergeGreen.copy(alpha = 0.18f) else WarmCoral.copy(alpha = 0.22f),
                                ) {
                                    Text(
                                        text = if (discoverable) "ON" else "OFF",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (discoverable) MergeGreen else WarmCoral,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            Text(
                                text = if (discoverable) {
                                    "Tap a Pulse on radar to inspect."
                                } else {
                                    "Switched off · Hidden from everyone nearby."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (discoverable) nimaColors.subtleText else Color(0xFFFFD6DF),
                            )
                        }

                        Switch(
                            checked = discoverable,
                            onCheckedChange = onToggleDiscoverable,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = ElectricViolet,
                                uncheckedThumbColor = WarmCoral,
                                uncheckedTrackColor = WarmCoral.copy(alpha = 0.24f),
                                uncheckedBorderColor = WarmCoral,
                            ),
                            modifier = Modifier.testTag("nearby_discoverable_switch"),
                        )
                    }
                }
            }

            // Short-range radio indicators & runtime permission request in Offline Basic mode
            if (edition == NimaEdition.BASIC_OFFLINE && shortRangeStatus != null) {
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, nimaColors.cardBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("short_range_radios_card"),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "Short-Range Offline Link",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                )
                                Text(
                                    text = "No Internet",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = nimaColors.subtleText,
                                )
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                RadioChip(
                                    icon = Icons.Rounded.WifiTethering,
                                    label = "Wi-Fi Direct / NSD",
                                    active = shortRangeStatus.wifiNsdActive || shortRangeStatus.wifiDirectActive,
                                )
                                RadioChip(
                                    icon = Icons.Rounded.Bluetooth,
                                    label = "Bluetooth / BLE",
                                    active = shortRangeStatus.bleActive || shortRangeStatus.bluetoothRfcommActive,
                                )
                                RadioChip(
                                    icon = Icons.Rounded.Nfc,
                                    label = if (shortRangeStatus.nfcSupported) "NFC Tap" else "NFC N/A",
                                    active = shortRangeStatus.nfcEnabled,
                                )
                            }

                            if (shortRangeStatus.missingPermissions.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = {
                                        shortRangePermissionsLauncher.launch(
                                            shortRangeStatus.missingPermissions.toTypedArray()
                                        )
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("grant_short_range_permissions_button"),
                                ) {
                                    Text(
                                        text = "Enable Wi-Fi & Bluetooth Discovery",
                                        color = nimaColors.softLavender,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (nearbyPulsesState is UiState.Loading) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            } else if (nearbyPulsesState is UiState.Error) {
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = nearbyPulsesState.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            }

            // Contact Us card on Radar page
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, nimaColors.cardBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { showContactSheet = true }
                        .testTag("contact_us_card"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SupportAgent,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.contact_us_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                            )
                            Text(
                                text = contactEmail,
                                style = MaterialTheme.typography.bodySmall,
                                color = nimaColors.softLavender,
                            )
                        }

                        Icon(
                            imageVector = Icons.Rounded.Email,
                            contentDescription = stringResource(R.string.contact_us_title),
                            tint = nimaColors.subtleText,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(6.dp)) }
        }
    }
}

@Composable
private fun RadioChip(
    icon: ImageVector,
    label: String,
    active: Boolean,
) {
    val nimaColors = LocalNimaColors.current
    val tint = if (active) MergeGreen else nimaColors.subtleText
    Surface(
        shape = RoundedCornerShape(50),
        color = if (active) MergeGreen.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, if (active) MergeGreen.copy(alpha = 0.5f) else nimaColors.cardBorder),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = tint,
            )
        }
    }
}

@Composable
private fun NearbyRadarBoard(
    currentUserId: String,
    isScanning: Boolean,
    pulses: List<PulseProfile>,
    hiRequests: List<HiRequest>,
    activeMerges: List<MergeConversation>,
    selectedPulseId: String?,
    nowMillis: Long,
    onPulseClick: (PulseProfile) -> Unit,
    onTurnOnDiscovery: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "nim_radar_sweep")
    val sweepAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 5200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "sweep_angle",
    )
    val pingAlpha by infiniteTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "ping_alpha",
    )

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        val boardSizePx = constraints.maxWidth.toFloat().coerceAtLeast(240f)
        val radiusPx = boardSizePx / 2f

        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxR = size.minDimension / 2f - 4.dp.toPx()
            val ringColor = if (isScanning) ElectricViolet else WarmCoral

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        ringColor.copy(alpha = if (isScanning) 0.16f else 0.08f),
                        Color(0xFF140F33).copy(alpha = 0.35f),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = maxR,
                ),
                radius = maxR,
                center = center,
            )

            val ringFractions = listOf(0.20f, 0.36f, 0.52f, 0.68f, 0.84f)
            ringFractions.forEach { frac ->
                drawCircle(
                    color = ringColor.copy(alpha = if (isScanning) 0.22f else 0.16f),
                    radius = maxR * frac,
                    center = center,
                    style = Stroke(width = 1.dp.toPx()),
                )
            }

            drawCircle(
                color = ringColor.copy(alpha = if (isScanning) 0.65f else 0.45f),
                radius = maxR,
                center = center,
                style = Stroke(width = 1.8.dp.toPx()),
            )

            drawLine(
                color = ringColor.copy(alpha = if (isScanning) 0.18f else 0.12f),
                start = Offset(center.x - maxR, center.y),
                end = Offset(center.x + maxR, center.y),
                strokeWidth = 1.dp.toPx(),
            )
            drawLine(
                color = ringColor.copy(alpha = if (isScanning) 0.18f else 0.12f),
                start = Offset(center.x, center.y - maxR),
                end = Offset(center.x, center.y + maxR),
                strokeWidth = 1.dp.toPx(),
            )

            if (isScanning) {
                rotate(degrees = sweepAngle, pivot = center) {
                    drawCircle(
                        brush = Brush.sweepGradient(
                            0.0f to Color.Transparent,
                            0.82f to Color.Transparent,
                            0.97f to ElectricViolet.copy(alpha = 0.28f),
                            1.0f to ElectricViolet.copy(alpha = 0.42f),
                            center = center,
                        ),
                        radius = maxR,
                        center = center,
                    )
                    drawLine(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.95f),
                                ElectricViolet.copy(alpha = 0.7f),
                            ),
                            start = center,
                            end = Offset(center.x + maxR, center.y),
                        ),
                        start = center,
                        end = Offset(center.x + maxR, center.y),
                        strokeWidth = 3.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }

                val speckCoords = listOf(
                    Offset(-0.55f, -0.46f),
                    Offset(0.62f, -0.25f),
                    Offset(-0.32f, 0.58f),
                )
                speckCoords.forEach { rel ->
                    drawCircle(
                        color = Color.White.copy(alpha = pingAlpha * 0.7f),
                        radius = 2.4.dp.toPx(),
                        center = Offset(center.x + maxR * rel.x, center.y + maxR * rel.y),
                    )
                }

                drawCircle(
                    color = ElectricViolet.copy(alpha = 0.30f),
                    radius = 18.dp.toPx(),
                    center = center,
                )
                drawCircle(
                    color = ElectricViolet.copy(alpha = 0.55f),
                    radius = 11.dp.toPx(),
                    center = center,
                )
                drawCircle(
                    color = Color.White,
                    radius = 5.5.dp.toPx(),
                    center = center,
                )
            }
        }

        if (isScanning) {
            val visibleNodes = pulses.take(8)
            visibleNodes.forEachIndexed { index, pulse ->
                val pairKey = NimaConstants.buildPairKey(currentUserId, pulse.userId)
                val isMerged = activeMerges.any { it.pairKey == pairKey }
                val isPendingHi = hiRequests.any {
                    it.pairKey == pairKey &&
                        it.senderId == currentUserId &&
                        it.parsedStatus == HiRequestStatus.PENDING &&
                        it.elapsedMillis(nowMillis) < NimaConstants.HI_MISSED_AFTER_MS
                }
                val isSelected = selectedPulseId == pulse.userId
                val nodeScale by animateFloatAsState(
                    targetValue = if (isSelected) 1.24f else 1.0f,
                    animationSpec = spring(dampingRatio = 0.65f, stiffness = 420f),
                    label = "radar_node_scale_${pulse.userId}",
                )

                val baseAngleDeg = (index * (360f / visibleNodes.size.coerceAtLeast(1))) - 90f
                val jitterDeg = ((pulse.userId.hashCode().absoluteValue % 24) - 12).toFloat()
                val angleRad = ((baseAngleDeg + jitterDeg) * PI / 180.0)
                val orbitFraction = when (index % 3) {
                    0 -> 0.42f
                    1 -> 0.64f
                    else -> 0.54f
                }
                val distPx = radiusPx * orbitFraction
                val dx = (cos(angleRad) * distPx).roundToInt()
                val dy = (sin(angleRad) * distPx).roundToInt()

                val dotColor = when {
                    isMerged -> MergeGreen
                    isPendingHi -> WarningAmber
                    else -> MergeGreen
                }

                Column(
                    modifier = Modifier
                        .offset { IntOffset(dx, dy) }
                        .scale(nodeScale)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onPulseClick(pulse) }
                        .minimumInteractiveComponentSize()
                        .padding(4.dp)
                        .testTag("radar_node_${pulse.userId}"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .then(
                                if (isSelected) {
                                    Modifier.border(2.5.dp, ElectricViolet, CircleShape)
                                } else {
                                    Modifier
                                }
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        PulseAvatar(
                            nickname = pulse.nickname,
                            avatarPreset = pulse.avatarPreset,
                            avatarBase64 = pulse.avatarBase64,
                            size = 54.dp,
                            preferInitialBadge = pulse.avatarBase64 == null,
                            showPulseRing = isMerged || isSelected,
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .size(13.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                                .border(2.dp, MaterialTheme.colorScheme.background, CircleShape)
                        )
                    }
                    Text(
                        text = pulse.nickname,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Color(0xEE180D1A),
                border = BorderStroke(1.5.dp, WarmCoral.copy(alpha = 0.85f)),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp)
                    .testTag("radar_discoverable_off_overlay"),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(WarmCoral.copy(alpha = 0.22f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VisibilityOff,
                            contentDescription = "Discovery off",
                            tint = WarmCoral,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Text(
                        text = "Discovery is OFF",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = WarmCoral,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = "You are invisible on the radar",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFFD6DF),
                        textAlign = TextAlign.Center,
                    )
                    Button(
                        onClick = onTurnOnDiscovery,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = WarmCoral,
                            contentColor = Color.White,
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("radar_turn_on_button"),
                    ) {
                        Text("Turn On", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
