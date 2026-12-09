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
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.MergeConversation
import com.example.model.NimaConstants
import com.example.model.UiState
import com.example.ui.components.PulseAvatar
import com.example.ui.theme.LocalNimaColors

@Composable
fun MergesScreen(
    currentUserId: String,
    activeMergesState: UiState<List<MergeConversation>>,
    nowMillis: Long,
    onOpenMerge: (String) -> Unit,
    onOpenProfile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nimaColors = LocalNimaColors.current

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        when (activeMergesState) {
            UiState.Loading -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }
            is UiState.Error -> {
                Box(
                    modifier = Modifier
                        .widthIn(max = 620.dp)
                        .fillMaxSize()
                        .padding(20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = activeMergesState.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            }
            is UiState.Success -> {
                val merges = activeMergesState.data
                if (merges.isEmpty()) {
                    // Exact centered empty state matching screenshot 13-49-42
                    Box(
                        modifier = Modifier
                            .widthIn(max = 620.dp)
                            .fillMaxSize()
                            .padding(horizontal = 28.dp, vertical = 16.dp),
                    ) {
                        IconButton(
                            onClick = onOpenProfile,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .testTag("merges_open_profile_button"),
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
                                    .size(76.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(34.dp),
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "No active merges",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                            )
                            Text(
                                text = "Accepted Hi requests will appear here until the merge expires.",
                                style = MaterialTheme.typography.bodyLarge,
                                color = nimaColors.subtleText,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.widthIn(max = 310.dp),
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
                                        text = "Merges",
                                        style = MaterialTheme.typography.headlineMedium,
                                        color = Color.White,
                                    )
                                    Text(
                                        text = "Private 10-minute connections · Activity resets timer.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = nimaColors.subtleText,
                                    )
                                }
                                IconButton(
                                    onClick = onOpenProfile,
                                    modifier = Modifier.testTag("merges_open_profile_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Person,
                                        contentDescription = "Profile",
                                        tint = nimaColors.subtleText,
                                    )
                                }
                            }
                        }

                        items(merges, key = { it.id }) { conv ->
                            MergeConversationRow(
                                currentUserId = currentUserId,
                                conversation = conv,
                                nowMillis = nowMillis,
                                onClick = { onOpenMerge(conv.id) },
                            )
                        }

                        item { Spacer(modifier = Modifier.height(8.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MergeConversationRow(
    currentUserId: String,
    conversation: MergeConversation,
    nowMillis: Long,
    onClick: () -> Unit,
) {
    val nimaColors = LocalNimaColors.current
    val partnerName = conversation.partnerName(currentUserId)
    val partnerAvatar = conversation.partnerAvatar(currentUserId)
    val unreadCount = conversation.unreadCountFor(currentUserId)
    val hasUnread = unreadCount > 0L
    val isTyping = conversation.isPartnerTyping(currentUserId)
    val remainingSec = (conversation.remainingMillis(NimaConstants.MERGE_DURATION_MS, nowMillis) / 1000L)
        .toInt()
        .coerceAtLeast(0)

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            1.dp,
            if (hasUnread) nimaColors.unreadGreen.copy(alpha = 0.65f) else nimaColors.cardBorder
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .testTag("merge_row_${conversation.id}"),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box {
                PulseAvatar(
                    nickname = partnerName,
                    avatarPreset = partnerAvatar,
                    size = 54.dp,
                    preferInitialBadge = true,
                    showPulseRing = true,
                )
                if (hasUnread) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(13.dp)
                            .clip(CircleShape)
                            .background(nimaColors.unreadGreen)
                            .testTag("merge_unread_dot_${conversation.id}")
                    )
                }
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
                        text = partnerName,
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (hasUnread) {
                        Surface(
                            color = nimaColors.unreadGreen.copy(alpha = 0.18f),
                            shape = RoundedCornerShape(50),
                        ) {
                            Text(
                                text = "$unreadCount new",
                                style = MaterialTheme.typography.labelSmall,
                                color = nimaColors.unreadGreen,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                }

                Text(
                    text = when {
                        isTyping -> "Typing..."
                        !conversation.lastMessageText.isNullOrBlank() -> conversation.lastMessageText
                        else -> "Tap to chat"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = when {
                        isTyping -> MaterialTheme.colorScheme.primary
                        hasUnread -> Color.White
                        else -> nimaColors.subtleText
                    },
                    fontWeight = if (hasUnread) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            MergeTimerPill(remainingSeconds = remainingSec)
        }
    }
}
