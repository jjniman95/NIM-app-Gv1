package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.model.InfoRequestStatus
import com.example.model.MergeMessage
import com.example.model.MergeMessageType
import com.example.model.SharedAboutCardData
import com.example.model.SharedSocialCardData
import com.example.model.UiState
import com.example.ui.components.PulseAvatar
import com.example.ui.theme.LocalNimaColors
import com.example.viewmodel.NimaViewModel

@Composable
fun ConversationScreen(
    conversationId: String,
    viewModel: NimaViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nimaColors = LocalNimaColors.current
    val conversation by viewModel.activeConversation.collectAsStateWithLifecycle()
    val messages by viewModel.conversationMessages.collectAsStateWithLifecycle()
    val nearbyPulsesState by viewModel.nearbyPulsesState.collectAsStateWithLifecycle()
    val remainingSeconds by viewModel.mergeRemainingSeconds.collectAsStateWithLifecycle()
    val currentUserId = viewModel.currentUserId

    var messageDraft by remember { mutableStateOf("") }
    var showEndDialog by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    // Start watching conversation & messages when screen enters; cancel cleanly on dispose
    LaunchedEffect(conversationId) {
        viewModel.startWatchingConversation(conversationId)
    }

    DisposableEffect(conversationId) {
        onDispose {
            viewModel.stopWatchingConversation()
        }
    }

    BackHandler {
        onNavigateBack()
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    val partnerName = conversation?.partnerName(currentUserId) ?: "Merge"
    val partnerAvatar = conversation?.partnerAvatar(currentUserId) ?: "nebula"
    val otherUid = conversation?.otherParticipantId(currentUserId) ?: ""
    val partnerAvatarBase64 = (nearbyPulsesState as? UiState.Success)?.data
        ?.firstOrNull { it.userId == otherUid }?.avatarBase64
    val isPartnerTyping = conversation?.isPartnerTyping(currentUserId) == true

    val hasPendingAbout = messages.any {
        it.parsedType == MergeMessageType.ABOUT_REQUEST &&
            it.parsedRequestStatus == InfoRequestStatus.PENDING
    }
    val hasPendingSocial = messages.any {
        it.parsedType == MergeMessageType.SOCIAL_REQUEST &&
            it.parsedRequestStatus == InfoRequestStatus.PENDING
    }

    if (showEndDialog) {
        AlertDialog(
            onDismissRequest = { showEndDialog = false },
            title = { Text("End Merge?") },
            text = {
                Text(
                    "This disconnects the Merge for both you and $partnerName and clears the temporary chat. Your profile stays saved."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showEndDialog = false
                        viewModel.endCurrentMerge()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.secondary,
                        contentColor = MaterialTheme.colorScheme.onSecondary,
                    ),
                    modifier = Modifier.testTag("confirm_end_merge_button"),
                ) {
                    Text(stringResource(R.string.action_end_merge))
                }
            },
            dismissButton = {
                TextButton(onClick = { showEndDialog = false }) {
                    Text("Keep Merging")
                }
            },
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, nimaColors.cardBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .statusBarsPadding()
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("conversation_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back to Merges",
                        )
                    }

                    PulseAvatar(
                        nickname = partnerName,
                        avatarPreset = partnerAvatar,
                        avatarBase64 = partnerAvatarBase64,
                        size = 40.dp,
                        preferInitialBadge = partnerAvatarBase64 == null,
                        showPulseRing = true,
                    )

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = partnerName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (isPartnerTyping) "Typing..." else "Active Merge",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isPartnerTyping) MaterialTheme.colorScheme.primary else nimaColors.subtleText,
                        )
                    }

                    MergeTimerPill(remainingSeconds = remainingSeconds)

                    TextButton(
                        onClick = { showEndDialog = true },
                        modifier = Modifier.testTag("end_merge_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.size(4.dp))
                        Text(
                            text = "End",
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                }
            }
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, nimaColors.cardBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.sendInfoRequest(MergeMessageType.ABOUT_REQUEST) },
                            enabled = !hasPendingAbout,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .testTag("request_about_pulse_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Badge,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.size(6.dp))
                            Text(
                                text = if (hasPendingAbout) "About Pending" else stringResource(R.string.action_about_pulse),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                            )
                        }

                        OutlinedButton(
                            onClick = { viewModel.sendInfoRequest(MergeMessageType.SOCIAL_REQUEST) },
                            enabled = !hasPendingSocial,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .testTag("request_social_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.size(6.dp))
                            Text(
                                text = if (hasPendingSocial) "Social Pending" else stringResource(R.string.action_social_involvement),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.secondary,
                                maxLines = 1,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = messageDraft,
                            onValueChange = { updated ->
                                if (updated.length <= 1000) {
                                    messageDraft = updated
                                    viewModel.onComposerTextChanged(updated)
                                }
                            },
                            placeholder = { Text("Message $partnerName...") },
                            shape = RoundedCornerShape(22.dp),
                            maxLines = 4,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("chat_message_input"),
                        )
                        FilledIconButton(
                            onClick = {
                                val text = messageDraft.trim()
                                if (text.isNotEmpty()) {
                                    viewModel.sendChatMessage(text)
                                    messageDraft = ""
                                    viewModel.onComposerTextChanged("")
                                }
                            },
                            enabled = messageDraft.isNotBlank(),
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                            modifier = Modifier
                                .size(50.dp)
                                .testTag("send_message_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = "Send message",
                            )
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(messages, key = { it.id.ifBlank { "${it.senderId}_${it.type}_${it.createdAt}" } }) { msg ->
                    when (msg.parsedType) {
                        MergeMessageType.SYSTEM -> {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    shape = RoundedCornerShape(50),
                                ) {
                                    Text(
                                        text = msg.text ?: "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = nimaColors.subtleText,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                        MergeMessageType.TEXT -> {
                            TextMessageBubble(
                                message = msg,
                                isMine = msg.senderId == currentUserId,
                                seenByPartner = otherUid.isNotBlank() && msg.seenBy.contains(otherUid),
                            )
                        }
                        MergeMessageType.ABOUT_REQUEST,
                        MergeMessageType.SOCIAL_REQUEST -> {
                            InfoRequestCard(
                                message = msg,
                                currentUserId = currentUserId,
                                partnerName = partnerName,
                                onAccept = { viewModel.respondToInfoRequest(msg, accept = true) },
                                onDecline = { viewModel.respondToInfoRequest(msg, accept = false) },
                                onResend = { viewModel.resendInfoRequest(msg) },
                                onCancel = { viewModel.cancelInfoRequest(msg.id) },
                            )
                        }
                        MergeMessageType.ABOUT_SHARED -> {
                            val parsed = SharedAboutCardData.fromMap(msg.sharedProfile)
                            if (parsed != null) {
                                AboutPulseSharedCard(data = parsed)
                            }
                        }
                        MergeMessageType.SOCIAL_SHARED -> {
                            val parsed = SharedSocialCardData.fromMap(msg.sharedSocial)
                            if (parsed != null) {
                                SocialSharedCard(
                                    senderNickname = msg.senderNickname.ifBlank { partnerName },
                                    data = parsed,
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
private fun TextMessageBubble(
    message: MergeMessage,
    isMine: Boolean,
    seenByPartner: Boolean,
) {
    val nimaColors = LocalNimaColors.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isMine) Alignment.End else Alignment.Start,
    ) {
        Surface(
            color = if (isMine) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            border = BorderStroke(
                1.dp,
                if (isMine) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f) else nimaColors.cardBorder
            ),
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isMine) 18.dp else 4.dp,
                bottomEnd = if (isMine) 4.dp else 18.dp,
            ),
            modifier = Modifier.widthIn(max = 310.dp),
        ) {
            Text(
                text = message.text ?: "",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
        if (isMine) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(top = 3.dp, end = 4.dp),
            ) {
                if (seenByPartner) {
                    Icon(
                        imageVector = Icons.Rounded.DoneAll,
                        contentDescription = "Seen",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(13.dp),
                    )
                }
                Text(
                    text = if (seenByPartner) "Seen" else "Sent",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (seenByPartner) MaterialTheme.colorScheme.primary else nimaColors.mutedText,
                )
            }
        }
    }
}
