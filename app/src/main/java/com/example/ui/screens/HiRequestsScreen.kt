package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.WavingHand
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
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
import com.example.R
import com.example.model.HiRequest
import com.example.model.HiRequestStatus
import com.example.model.NimaConstants
import com.example.model.PulseProfile
import com.example.ui.components.PulseAvatar
import com.example.ui.theme.LocalNimaColors

@Composable
fun HiRequestsScreen(
    currentUserId: String,
    hiRequests: List<HiRequest>,
    nearbyPulses: List<PulseProfile> = emptyList(),
    nowMillis: Long,
    onAccept: (HiRequest) -> Unit,
    onDecline: (HiRequest) -> Unit,
    onBan: (HiRequest) -> Unit,
    modifier: Modifier = Modifier,
) {
    val nimaColors = LocalNimaColors.current
    val avatarByUserId = nearbyPulses.associate { it.userId to it.avatarBase64 }

    // Only display receiving AND pending Hi requests
    val incomingPendingRequests = hiRequests.filter { req ->
        req.receiverId == currentUserId &&
            req.parsedStatus == HiRequestStatus.PENDING &&
            req.elapsedMillis(nowMillis) < NimaConstants.HI_MISSED_AFTER_MS
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        if (incomingPendingRequests.isEmpty()) {
            Box(
                modifier = Modifier
                    .widthIn(max = 620.dp)
                    .fillMaxSize()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
            ) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(76.dp)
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
                        text = "No pending Hi requests",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = "Incoming pending Hi requests from nearby Pulses will appear here.",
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
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "Hi",
                            style = MaterialTheme.typography.headlineMedium,
                            color = Color.White,
                        )
                        Text(
                            text = "Pending incoming requests · Accept to Merge, Decline anytime, or Ban for 10 min.",
                            style = MaterialTheme.typography.bodySmall,
                            color = nimaColors.subtleText,
                        )
                    }
                }

                items(incomingPendingRequests, key = { it.id }) { req ->
                    PendingIncomingHiCard(
                        request = req,
                        senderAvatarBase64 = avatarByUserId[req.senderId],
                        nowMillis = nowMillis,
                        onAccept = { onAccept(req) },
                        onDecline = { onDecline(req) },
                        onBan = { onBan(req) },
                    )
                }

                item { Spacer(modifier = Modifier.height(8.dp)) }
            }
        }
    }
}

@Composable
private fun PendingIncomingHiCard(
    request: HiRequest,
    senderAvatarBase64: String?,
    nowMillis: Long,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onBan: () -> Unit,
) {
    val nimaColors = LocalNimaColors.current
    val remainingSec = ((NimaConstants.HI_MISSED_AFTER_MS - request.elapsedMillis(nowMillis)) / 1000L)
        .coerceAtLeast(0L)
    val mins = remainingSec / 60L
    val secs = remainingSec % 60L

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
                    nickname = request.senderNickname,
                    avatarPreset = request.senderAvatarPreset,
                    avatarBase64 = senderAvatarBase64,
                    size = 50.dp,
                    preferInitialBadge = senderAvatarBase64 == null,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = request.senderNickname,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Nearby Pulse wants to connect.",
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
                        Text(
                            text = "Pending · ${mins}m ${secs}s",
                            style = MaterialTheme.typography.bodySmall,
                            color = nimaColors.mutedText,
                        )
                    }
                }

                Surface(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(50),
                ) {
                    Text(
                        text = "Pending",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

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
