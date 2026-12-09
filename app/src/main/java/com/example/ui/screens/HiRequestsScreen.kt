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
import androidx.compose.material.icons.rounded.NotificationsOff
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
import androidx.compose.material3.TextButton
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
import com.example.ui.components.PulseAvatar
import com.example.ui.theme.LocalNimaColors
import com.example.ui.theme.MergeGreen

@Composable
fun HiRequestsScreen(
    currentUserId: String,
    hiRequests: List<HiRequest>,
    silencedSendersUntil: Map<String, Long>,
    nowMillis: Long,
    onAccept: (HiRequest) -> Unit,
    onDecline: (HiRequest) -> Unit,
    onSilenceFiveMin: (HiRequest) -> Unit,
    onOpenMerge: (String) -> Unit,
    onOpenProfile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nimaColors = LocalNimaColors.current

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
                        text = "Incoming waves and Hi requests you send will appear here for up to 10 minutes.",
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
                                text = "Unanswered waves mark Hi Missed after 2m and clear after 10m.",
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
                    HiRequestCard(
                        currentUserId = currentUserId,
                        request = req,
                        silencedUntil = silencedSendersUntil[req.senderId] ?: 0L,
                        nowMillis = nowMillis,
                        onAccept = { onAccept(req) },
                        onDecline = { onDecline(req) },
                        onSilenceFiveMin = { onSilenceFiveMin(req) },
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
    silencedUntil: Long,
    nowMillis: Long,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onSilenceFiveMin: () -> Unit,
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
    val isSilenced = isIncoming && nowMillis < silencedUntil

    // Screenshot 13-49-39 style for Merged / Accepted card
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
                        text = "Nearby Pulse wants to merge.",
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
        HiRequestStatus.ACCEPTED -> "Pulses Merged"
    }

    val statusColor = when (effectiveStatus) {
        HiRequestStatus.PENDING -> MaterialTheme.colorScheme.primary
        HiRequestStatus.MISSED -> nimaColors.warningAmber
        HiRequestStatus.DECLINED -> nimaColors.mutedText
        HiRequestStatus.ACCEPTED -> MergeGreen
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, nimaColors.cardBorder),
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
                    size = 50.dp,
                    preferInitialBadge = true,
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
                        text = if (isIncoming) "Nearby Pulse wants to merge." else "Hi sent · Waiting for response",
                        style = MaterialTheme.typography.bodySmall,
                        color = nimaColors.subtleText,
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
                        val mins = remainingToDeleteSec / 60L
                        val secs = remainingToDeleteSec % 60L
                        Text(
                            text = "Clears in ${mins}m ${secs}s",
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onDecline,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, nimaColors.cardBorder),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("hi_decline_button_${request.id}"),
                    ) {
                        Text(stringResource(R.string.action_decline), color = nimaColors.subtleText)
                    }
                    Button(
                        onClick = onAccept,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = Color.White,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("hi_accept_button_${request.id}"),
                    ) {
                        Text(stringResource(R.string.action_accept))
                    }
                }

                if (!isSilenced) {
                    TextButton(
                        onClick = onSilenceFiveMin,
                        modifier = Modifier
                            .align(Alignment.End)
                            .testTag("silence_5m_button_${request.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsOff,
                            contentDescription = null,
                            tint = nimaColors.mutedText,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text(
                            text = "Silent for 5 min",
                            style = MaterialTheme.typography.labelMedium,
                            color = nimaColors.subtleText,
                        )
                    }
                } else {
                    Text(
                        text = "Popups silenced for 5 minutes",
                        style = MaterialTheme.typography.bodySmall,
                        color = nimaColors.mutedText,
                    )
                }
            }
        }
    }
}
