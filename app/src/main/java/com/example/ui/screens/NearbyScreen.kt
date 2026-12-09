package com.example.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.WavingHand
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.HiRequest
import com.example.model.HiRequestStatus
import com.example.model.MergeConversation
import com.example.model.NimaConstants
import com.example.model.PulseProfile
import com.example.model.UiState
import com.example.ui.components.PulseAvatar
import com.example.ui.theme.ElectricViolet
import com.example.ui.theme.LocalNimaColors
import com.example.ui.theme.MergeGreen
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
    myProfile: PulseProfile?,
    nearbyPulsesState: UiState<List<PulseProfile>>,
    hiRequests: List<HiRequest>,
    activeMerges: List<MergeConversation>,
    sendingHiToIds: Set<String>,
    nowMillis: Long,
    onToggleDiscoverable: (Boolean) -> Unit,
    onSendHi: (PulseProfile) -> Unit,
    onOpenMerge: (String) -> Unit,
    onOpenProfile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nimaColors = LocalNimaColors.current
    val discoverable = myProfile?.discoverable == true
    val pulses = (nearbyPulsesState as? UiState.Success)?.data ?: emptyList()
    var inspectedPulse by remember { mutableStateOf<PulseProfile?>(null) }

    if (inspectedPulse != null) {
        val target = inspectedPulse!!
        val pairKey = NimaConstants.buildPairKey(currentUserId, target.userId)
        val activeMerge = activeMerges.firstOrNull { it.pairKey == pairKey }
        val pendingOutgoing = hiRequests.any {
            it.pairKey == pairKey &&
                it.senderId == currentUserId &&
                it.parsedStatus == HiRequestStatus.PENDING &&
                it.elapsedMillis(nowMillis) < NimaConstants.HI_MISSED_AFTER_MS
        }
        val isSending = sendingHiToIds.contains(target.userId)

        ModalBottomSheet(
            onDismissRequest = { inspectedPulse = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                PulseAvatar(
                    nickname = target.nickname,
                    avatarPreset = target.avatarPreset,
                    avatarBase64 = target.avatarBase64,
                    size = 76.dp,
                    preferInitialBadge = target.avatarBase64 == null,
                    showPulseRing = activeMerge != null,
                )
                Text(
                    text = target.nickname,
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                )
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
                                .height(52.dp),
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
                                .height(52.dp),
                        ) {
                            Icon(Icons.Rounded.WavingHand, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(8.dp))
                            Text(stringResource(R.string.action_send_hi))
                        }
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
            // Centered "Nearby Pulses" + "People around you" with top-right profile avatar button
            item {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 52.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "Nearby Pulses",
                            style = MaterialTheme.typography.headlineMedium,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = if (discoverable) "People around you" else "Discoverable paused",
                            style = MaterialTheme.typography.bodyLarge,
                            color = nimaColors.subtleText,
                            textAlign = TextAlign.Center,
                        )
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

            // Sweeping Purple Radar with real discovered Pulses plotted radially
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
                        nowMillis = nowMillis,
                        onPulseClick = { inspectedPulse = it },
                        modifier = Modifier
                            .widthIn(max = 370.dp)
                            .fillMaxWidth()
                            .aspectRatio(1f),
                    )
                }
            }

            // Bottom "N Pulses nearby" summary card matching screenshot
            item {
                val countLabel = if (pulses.size == 1) "1 Pulse nearby" else "${pulses.size} Pulses nearby"
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, nimaColors.cardBorder),
                    modifier = Modifier.fillMaxWidth(),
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
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Radar,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp),
                            )
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = countLabel,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                            )
                            Text(
                                text = if (discoverable) {
                                    "Make sure NIM is open on nearby devices."
                                } else {
                                    "Turn Discoverable on to appear on radar."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = nimaColors.subtleText,
                            )
                        }

                        Switch(
                            checked = discoverable,
                            onCheckedChange = onToggleDiscoverable,
                            modifier = Modifier.testTag("nearby_discoverable_switch"),
                        )
                    }
                }
            }

            // Show compact list cards below the radar card when Pulses or loading/error states exist
            when (nearbyPulsesState) {
                UiState.Loading -> {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                }
                is UiState.Error -> {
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
                is UiState.Success -> {
                    if (pulses.isNotEmpty()) {
                        items(pulses, key = { it.userId }) { pulse ->
                            val pairKey = NimaConstants.buildPairKey(currentUserId, pulse.userId)
                            val activeMerge = activeMerges.firstOrNull { it.pairKey == pairKey }
                            val pendingOutgoing = hiRequests.any {
                                it.pairKey == pairKey &&
                                    it.senderId == currentUserId &&
                                    it.parsedStatus == HiRequestStatus.PENDING &&
                                    it.elapsedMillis(nowMillis) < NimaConstants.HI_MISSED_AFTER_MS
                            }
                            val isSending = sendingHiToIds.contains(pulse.userId)

                            NearbyPulseCard(
                                pulse = pulse,
                                activeMergeId = activeMerge?.id,
                                hasPendingOutgoingHi = pendingOutgoing,
                                isSending = isSending,
                                onSendHi = { onSendHi(pulse) },
                                onOpenMerge = onOpenMerge,
                            )
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(6.dp)) }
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
    nowMillis: Long,
    onPulseClick: (PulseProfile) -> Unit,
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

            // Dark violet interior glow
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        ElectricViolet.copy(alpha = 0.16f),
                        Color(0xFF140F33).copy(alpha = 0.35f),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = maxR,
                ),
                radius = maxR,
                center = center,
            )

            // Concentric radar rings
            val ringFractions = listOf(0.20f, 0.36f, 0.52f, 0.68f, 0.84f)
            ringFractions.forEach { frac ->
                drawCircle(
                    color = ElectricViolet.copy(alpha = 0.22f),
                    radius = maxR * frac,
                    center = center,
                    style = Stroke(width = 1.dp.toPx()),
                )
            }

            // Outer glowing ring
            drawCircle(
                color = ElectricViolet.copy(alpha = 0.65f),
                radius = maxR,
                center = center,
                style = Stroke(width = 1.8.dp.toPx()),
            )

            // Crosshair lines
            drawLine(
                color = ElectricViolet.copy(alpha = 0.18f),
                start = Offset(center.x - maxR, center.y),
                end = Offset(center.x + maxR, center.y),
                strokeWidth = 1.dp.toPx(),
            )
            drawLine(
                color = ElectricViolet.copy(alpha = 0.18f),
                start = Offset(center.x, center.y - maxR),
                end = Offset(center.x, center.y + maxR),
                strokeWidth = 1.dp.toPx(),
            )

            // Rotating sweep wedge + leading ray when discoverable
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

                // Subtle ambient signal specks on rings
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
            }

            // Center "You" glowing beacon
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

        // Real discovered nearby Pulses plotted around the radar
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

            // Deterministic polar placement distributed cleanly without overlaps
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
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onPulseClick(pulse) }
                    .minimumInteractiveComponentSize()
                    .padding(4.dp)
                    .testTag("radar_node_${pulse.userId}"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(modifier = Modifier.size(54.dp)) {
                    PulseAvatar(
                        nickname = pulse.nickname,
                        avatarPreset = pulse.avatarPreset,
                        avatarBase64 = pulse.avatarBase64,
                        size = 54.dp,
                        preferInitialBadge = pulse.avatarBase64 == null,
                        showPulseRing = isMerged,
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
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NearbyPulseCard(
    pulse: PulseProfile,
    activeMergeId: String?,
    hasPendingOutgoingHi: Boolean,
    isSending: Boolean,
    onSendHi: () -> Unit,
    onOpenMerge: (String) -> Unit,
) {
    val nimaColors = LocalNimaColors.current

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = if (activeMergeId != null) {
                MergeGreen.copy(alpha = 0.55f)
            } else {
                nimaColors.cardBorder
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("nearby_pulse_card_${pulse.userId}"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                PulseAvatar(
                    nickname = pulse.nickname,
                    avatarPreset = pulse.avatarPreset,
                    avatarBase64 = pulse.avatarBase64,
                    size = 52.dp,
                    preferInitialBadge = pulse.avatarBase64 == null,
                    showPulseRing = activeMergeId != null,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = pulse.nickname,
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!pulse.vibeZone.isNullOrBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.LocationOn,
                                contentDescription = null,
                                tint = nimaColors.subtleText,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = pulse.vibeZone,
                                style = MaterialTheme.typography.bodySmall,
                                color = nimaColors.subtleText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        Text(
                            text = "Nearby Pulse",
                            style = MaterialTheme.typography.bodySmall,
                            color = nimaColors.subtleText,
                        )
                    }
                }

                when {
                    activeMergeId != null -> {
                        FilledTonalButton(
                            onClick = { onOpenMerge(activeMergeId) },
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MergeGreen.copy(alpha = 0.18f),
                                contentColor = MergeGreen,
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("pulse_merged_button_${pulse.userId}"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Merged")
                        }
                    }
                    hasPendingOutgoingHi -> {
                        FilledTonalButton(
                            onClick = {},
                            enabled = false,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("pulse_hi_sent_button_${pulse.userId}"),
                        ) {
                            Text("Hi Sent")
                        }
                    }
                    else -> {
                        Button(
                            onClick = onSendHi,
                            enabled = !isSending,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = Color.White,
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("send_hi_button_${pulse.userId}"),
                        ) {
                            if (isSending) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = Color.White,
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.WavingHand,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.size(6.dp))
                                Text(stringResource(R.string.action_send_hi))
                            }
                        }
                    }
                }
            }

            if (pulse.interests.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    pulse.interests.take(4).forEach { tag ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(50),
                        ) {
                            Text(
                                text = tag,
                                style = MaterialTheme.typography.labelMedium,
                                color = nimaColors.subtleText,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
