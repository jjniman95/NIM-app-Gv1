package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.HiRequest
import com.example.ui.theme.LocalNimaColors

/**
 * Ephemeral incoming Hi notification popup (0-1 minute window).
 * Swipe away hides the popup ONLY without declining, banning, or deleting the request.
 * Shows Accept, Decline (no cooldown), and Ban (10-minute cooldown).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HiPopupBanner(
    request: HiRequest?,
    avatarBase64: String? = null,
    onAccept: (HiRequest) -> Unit,
    onDecline: (HiRequest) -> Unit,
    onBan: (HiRequest) -> Unit,
    onSwipeDismiss: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val nimaColors = LocalNimaColors.current

    AnimatedVisibility(
        visible = request != null,
        enter = slideInVertically(initialOffsetY = { -it }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut(),
        modifier = modifier,
    ) {
        if (request != null) {
            key(request.id) {
                val dismissState = rememberSwipeToDismissBoxState(
                    confirmValueChange = { value ->
                        if (value != SwipeToDismissBoxValue.Settled) {
                            onSwipeDismiss(request.id)
                            true
                        } else {
                            false
                        }
                    }
                )

                SwipeToDismissBox(
                    state = dismissState,
                    backgroundContent = {},
                    modifier = Modifier
                        .widthIn(max = 540.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    tonalElevation = 8.dp,
                    shadowElevation = 10.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("hi_popup_banner"),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            PulseAvatar(
                                nickname = request.senderNickname,
                                avatarPreset = request.senderAvatarPreset,
                                avatarBase64 = avatarBase64,
                                size = 46.dp,
                                preferInitialBadge = avatarBase64 == null,
                                showPulseRing = true,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "INCOMING HI PULSE",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = nimaColors.softLavender,
                                )
                                Text(
                                    text = "${request.senderNickname} waved at you",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "Swipe away to check later in Hi",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = nimaColors.subtleText,
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = { onDecline(request) },
                                border = BorderStroke(1.dp, nimaColors.cardBorder),
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("popup_decline_button"),
                            ) {
                                Text(
                                    text = stringResource(R.string.action_decline),
                                    color = nimaColors.subtleText,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                            OutlinedButton(
                                onClick = { onBan(request) },
                                border = BorderStroke(1.dp, nimaColors.mergeCoral.copy(alpha = 0.65f)),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = nimaColors.mergeCoral,
                                ),
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier
                                    .weight(0.9f)
                                    .height(48.dp)
                                    .testTag("popup_ban_button"),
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
                                onClick = { onAccept(request) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier
                                    .weight(1.1f)
                                    .height(48.dp)
                                    .testTag("popup_accept_button"),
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
        }
    }
}
