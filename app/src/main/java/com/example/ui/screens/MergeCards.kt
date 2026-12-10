package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AlternateEmail
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.InfoRequestStatus
import com.example.model.MergeMessage
import com.example.model.MergeMessageType
import com.example.model.SharedAboutCardData
import com.example.model.SharedSocialCardData
import com.example.ui.components.LargePulsePhoto
import com.example.ui.theme.LocalNimaColors
import java.util.Locale

@Composable
fun MergeTimerPill(
    remainingSeconds: Int,
    modifier: Modifier = Modifier,
) {
    val nimaColors = LocalNimaColors.current
    val mins = (remainingSeconds / 60).coerceAtLeast(0)
    val secs = (remainingSeconds % 60).coerceAtLeast(0)
    val formatted = String.format(Locale.US, "%02d:%02d", mins, secs)
    val isUrgent = remainingSeconds < 120
    val tint = if (isUrgent) nimaColors.mergeCoral else nimaColors.softLavender
    val bg = if (isUrgent) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primaryContainer

    Surface(
        color = bg,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.4f)),
        modifier = modifier.testTag("merge_timer_pill"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Timer,
                contentDescription = "Remaining merge time",
                tint = tint,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = formatted,
                style = MaterialTheme.typography.labelSmall,
                color = tint,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
fun InfoRequestCard(
    message: MergeMessage,
    currentUserId: String,
    partnerName: String,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onResend: () -> Unit = {},
    onCancel: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val nimaColors = LocalNimaColors.current
    val isAbout = message.parsedType == MergeMessageType.ABOUT_REQUEST
    val title = if (isAbout) "About Pulse Request" else "Social Involvement Request"
    val isSender = message.senderId == currentUserId

    when (message.parsedRequestStatus) {
        InfoRequestStatus.ACCEPTED -> {
            // Accepted request cards must no longer remain actionable
            Box(
                modifier = modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(50),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = nimaColors.softLavender,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = if (isAbout) "About Pulse shared" else "Social Involvement shared",
                            style = MaterialTheme.typography.labelMedium,
                            color = nimaColors.softLavender,
                        )
                    }
                }
            }
        }
        InfoRequestStatus.DECLINED -> {
            Box(
                modifier = modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, nimaColors.cardBorder),
                ) {
                    Text(
                        text = "$title · ${stringResource(R.string.request_declined)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = nimaColors.mutedText,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }
        InfoRequestStatus.PENDING -> {
            if (isSender) {
                Box(
                    modifier = modifier.fillMaxWidth(),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, nimaColors.cardBorder),
                        modifier = Modifier.widthIn(max = 310.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = if (isAbout) Icons.Rounded.Badge else Icons.Rounded.Share,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "Asked for $partnerName's ${if (isAbout) "About Pulse" else "Socials"} · Waiting",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = nimaColors.subtleText,
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Resend",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = nimaColors.softLavender,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(onClick = onResend)
                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                        .testTag("info_resend_${message.id}"),
                                )
                                Text(
                                    text = "Cancel",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = nimaColors.mutedText,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(onClick = onCancel)
                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                        .testTag("info_cancel_${message.id}"),
                                )
                            }
                        }
                    }
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                    modifier = modifier
                        .fillMaxWidth()
                        .testTag("incoming_info_request_card_${message.id}"),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = if (isAbout) Icons.Rounded.Person else Icons.Rounded.Share,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Column {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    text = "${message.senderNickname} would like to view your ${if (isAbout) "Pulse profile" else "social handles"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = nimaColors.subtleText,
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = onDecline,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, nimaColors.cardBorder),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("info_decline_${message.id}"),
                            ) {
                                Text(stringResource(R.string.action_decline), color = nimaColors.subtleText)
                            }
                            Button(
                                onClick = onAccept,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("info_accept_${message.id}"),
                            ) {
                                Text(stringResource(R.string.action_accept))
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AboutPulseSharedCard(
    data: SharedAboutCardData,
    modifier: Modifier = Modifier,
) {
    val nimaColors = LocalNimaColors.current

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("about_pulse_shared_card"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LargePulsePhoto(
                nickname = data.nickname,
                avatarPreset = data.avatarPreset,
                avatarBase64 = data.avatarBase64,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(200.dp),
            )

            Column(
                modifier = Modifier.padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = data.nickname,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    val metaParts = listOfNotNull(
                        data.age?.toString(),
                        data.gender,
                    )
                    if (metaParts.isNotEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(50),
                        ) {
                            Text(
                                text = metaParts.joinToString(" · "),
                                style = MaterialTheme.typography.labelMedium,
                                color = nimaColors.softLavender,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }

                if (!data.bio.isNullOrBlank()) {
                    Text(
                        text = data.bio,
                        style = MaterialTheme.typography.bodyLarge,
                        color = nimaColors.subtleText,
                    )
                }

                if (data.interests.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        data.interests.forEach { tag ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, nimaColors.cardBorder),
                            ) {
                                Text(
                                    text = tag,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SocialSharedCard(
    senderNickname: String,
    data: SharedSocialCardData,
    modifier: Modifier = Modifier,
) {
    val nimaColors = LocalNimaColors.current
    val clipboard = LocalClipboardManager.current
    var copiedField by remember { mutableStateOf<String?>(null) }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("social_shared_card"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "$senderNickname's Social Involvement",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.secondary,
            )

            data.instagram?.let { value ->
                SocialDetailRow(
                    icon = Icons.Rounded.AlternateEmail,
                    label = "Instagram",
                    value = value,
                    copied = copiedField == "ig",
                    onCopy = {
                        clipboard.setText(AnnotatedString(value))
                        copiedField = "ig"
                    },
                )
            }
            data.xHandle?.let { value ->
                SocialDetailRow(
                    icon = Icons.Rounded.AlternateEmail,
                    label = "X / Twitter",
                    value = value,
                    copied = copiedField == "x",
                    onCopy = {
                        clipboard.setText(AnnotatedString(value))
                        copiedField = "x"
                    },
                )
            }
            data.linkedin?.let { value ->
                SocialDetailRow(
                    icon = Icons.Rounded.Link,
                    label = "LinkedIn / Web",
                    value = value,
                    copied = copiedField == "li",
                    onCopy = {
                        clipboard.setText(AnnotatedString(value))
                        copiedField = "li"
                    },
                )
            }
            data.phone?.let { value ->
                SocialDetailRow(
                    icon = Icons.Rounded.Phone,
                    label = "Phone / WhatsApp",
                    value = value,
                    copied = copiedField == "ph",
                    onCopy = {
                        clipboard.setText(AnnotatedString(value))
                        copiedField = "ph"
                    },
                )
            }
            data.note?.let { value ->
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = nimaColors.subtleText,
                )
            }
        }
    }
}

@Composable
private fun SocialDetailRow(
    icon: ImageVector,
    label: String,
    value: String,
    copied: Boolean,
    onCopy: () -> Unit,
) {
    val nimaColors = LocalNimaColors.current
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onCopy),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(18.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = nimaColors.mutedText,
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Icon(
                imageVector = Icons.Rounded.ContentCopy,
                contentDescription = "Copy $label",
                tint = if (copied) MaterialTheme.colorScheme.primary else nimaColors.mutedText,
                modifier = Modifier.size(16.dp),
            )
            if (copied) {
                Spacer(modifier = Modifier.size(2.dp))
                Text(
                    text = "Copied",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}
