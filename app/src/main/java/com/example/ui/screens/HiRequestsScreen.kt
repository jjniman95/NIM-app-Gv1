package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.WavingHand
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.HiRequest
import com.example.model.HiRequestStatus
import com.example.model.NimaConstants
import com.example.model.PulseProfile
import com.example.ui.components.PulseAvatar
import com.example.ui.theme.LocalNimaColors
import com.example.ui.theme.MergeGreen

@Composable
fun HiRequestsScreen(
    currentUserId: String,
    hiRequests: List<HiRequest>,
    nearbyPulses: List<PulseProfile> = emptyList(),
    nowMillis: Long,
    onAccept: (HiRequest) -> Unit,
    onDecline: (HiRequest) -> Unit,
    onBan: (HiRequest) -> Unit,
    onOpenMerge: (String) -> Unit,
    onOpenProfile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nimaColors = LocalNimaColors.current
    val avatarByUserId = nearbyPulses.associate { it.userId to it.avatarBase64 }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        if (hiRequests.isEmpty()) {
            Box(
                modifier = Modifier
                    .widthIn(max = 620.dp)
                    .fillMaxSize()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
            ) {
                IconButton(
                    onClick = onOpenProfile,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .testTag("hi_open_profile_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Person,
                        contentDescription = "Profile",
                        tint = nimaColors.subtleText,
                    )
                }

                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(74.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WavingHand,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(34.dp),
                        )
                    }
                    Text(
                        text = "No Hi requests",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                    Text(
                        text = "Incoming waves and Hi requests you send will appear here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = nimaColors.subtleText,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(max = 300.dp),
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 620.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "Hi",
                                style = MaterialTheme.typography.headlineMedium,
                                color = Color.White,
                            )
                            Text(
                                text = "Accept to Merge, Decline anytime, or Ban for 10 minutes.",
                                style = MaterialTheme.typography.bodySmall,
                                color = nimaColors.subtleText,
                            )
                        }
                        IconButton(
                            onClick = onOpenProfile,
                            modifier = Modifier.testTag("hi_open_profile_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = "Profile",
                                tint = nimaColors.subtleText,
                            )
                        }
                    }
                }

                items(hiRequests, key = { it.id }) { req ->
                    val partnerUid = if (req.receiverId == currentUserId) req.senderId else req.receiverId
                    HiRequestCard(
                        currentUserId = currentUserId,
                        request = req,
                        partnerAvatarBase64 = avatarByUserId[partnerUid],
                        nowMillis = nowMillis,
                        onAccept = { onAccept(req) },
                        onDecline = { onDecline(req) },
                        onBan = { onBan(req) },
                        onOpenMerge = onOpenMerge,
                    )
                }

                item { Spacer(modifier = Modifier.height(8.dp)) }
            }
        }
    }
}

@Composable
private fun HiRequestCard(
    currentUserId: String,
    request: HiRequest,
    partnerAvatarBase64: String?,
    nowMillis: Long,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onBan: () -> Unit,
    onOpenMerge: (String) -> Unit,
) {
    val nimaColors = LocalNimaColors.current
    val isIncoming = request.receiverId == currentUserId
    val partnerName = if (isIncoming) request.senderNickname else request.receiverNickname
    val partnerAvatar = if (isIncoming) request.senderAvatarPreset else request.receiverAvatarPreset
    val elapsedMs = request.elapsedMillis(nowMillis)
    val remainingToDeleteSec = ((NimaConstants.HI_DELETE_AFTER_MS - elapsedMs) / 1000L).coerceAtLeast(0L)

    val effectiveStatus = when {
        request.parsedStatus == HiRequestStatus.PENDING &&
            elapsedMs >= NimaConstants.HI_MISSED_AFTER_MS -> HiRequestStatus.MISSED
        else -> request.parsedStatus
    }

    if (effectiveStatus == HiRequestStatus.ACCEPTED && !request.conversationId.isNullOrBlank()) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, nimaColors.cardBorder),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .clickable { onOpenMerge(request.conversationId) }
                .testTag("hi_request_card_${request.id}"),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(MergeGreen),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = "Pulses Merged",
                        tint = Color.White,
                        modifier = Modifier.size(28.dp),
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = partnerName,
                        style = MaterialTheme.typography.titleLarge,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Pulses Merged",
                        style = MaterialTheme.typography.bodyLarge,
                        color = Color(0xFFE5E7EB),
                    )
                    Text(
                        text = "Tap to open Merge conversation.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = nimaColors.subtleText,
                    )
                }
            }
        }
        return
    }

    val statusLabel = when (effectiveStatus) {
        HiRequestStatus.PENDING -> if (isIncoming) "Waiting" else "Pending"
        HiRequestStatus.MISSED -> stringResource(R.string.hi_missed)
        HiRequestStatus.DECLINED -> "Declined"
        HiRequestStatus.BANNED -> "Banned"
        HiRequestStatus.ACCEPTED -> "Pulses Merged"
    }

    val statusColor = when (effectiveStatus) {
        HiRequestStatus.PENDING -> MaterialTheme.colorScheme.primary
        HiRequestStatus.MISSED -> nimaColors.warningAmber
        HiRequestStatus.DECLINED -> nimaColors.mutedText
        HiRequestStatus.BANNED -> nimaColors.mergeCoral
        HiRequestStatus.ACCEPTED -> MergeGreen
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = if (effectiveStatus == HiRequestStatus.BANNED) {
                nimaColors.mergeCoral.copy(alpha = 0.55f)
            } else {
                nimaColors.cardBorder
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hi_request_card_${request.id}"),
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
                    nickname = partnerName,
                    avatarPreset = partnerAvatar,
                    avatarBase64 = partnerAvatarBase64,
                    size = 50.dp,
                    preferInitialBadge = partnerAvatarBase64 == null,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = partnerName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = when {
                            effectiveStatus == HiRequestStatus.BANNED && isIncoming ->
                                "Banned from sending Hi for 10 min"
                            effectiveStatus == HiRequestStatus.BANNED ->
                                "10-minute ban active · Cannot send Hi"
                            effectiveStatus == HiRequestStatus.DECLINED && !isIncoming ->
                                "Declined · You can send Hi again anytime"
                            isIncoming -> "Nearby Pulse wants to merge."
                            else -> "Hi sent · Waiting for response"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (effectiveStatus == HiRequestStatus.BANNED) nimaColors.mergeCoral else nimaColors.subtleText,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Schedule,
                            contentDescription = null,
                            tint = nimaColors.mutedText,
                            modifier = Modifier.size(13.dp),
                        )
                        val displaySec = if (effectiveStatus == HiRequestStatus.BANNED) {
                            ((request.banRemainingMillis(nowMillis) + 999L) / 1000L).coerceAtLeast(0L)
                        } else {
                            remainingToDeleteSec
                        }
                        val mins = displaySec / 60L
                        val secs = displaySec % 60L
                        Text(
                            text = if (effectiveStatus == HiRequestStatus.BANNED) {
                                "Ban ends in ${mins}m ${secs}s"
                            } else {
                                "Clears in ${mins}m ${secs}s"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = nimaColors.mutedText,
                        )
                    }
                }

                Surface(
                    color = statusColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(50),
                ) {
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            if (isIncoming && effectiveStatus == HiRequestStatus.PENDING) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onDecline,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, nimaColors.cardBorder),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("hi_decline_button_${request.id}"),
                    ) {
                        Text(
                            text = stringResource(R.string.action_decline),
                            color = nimaColors.subtleText,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    OutlinedButton(
                        onClick = onBan,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, nimaColors.mergeCoral.copy(alpha = 0.65f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = nimaColors.mergeCoral,
                        ),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier
                            .weight(0.9f)
                            .height(48.dp)
                            .testTag("hi_ban_button_${request.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Block,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.size(4.dp))
                        Text(
                            text = stringResource(R.string.action_ban),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Button(
                        onClick = onAccept,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = Color.White,
                        ),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier
                            .weight(1.1f)
                            .height(48.dp)
                            .testTag("hi_accept_button_${request.id}"),
                    ) {
                        Text(
                            text = stringResource(R.string.action_accept),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}
