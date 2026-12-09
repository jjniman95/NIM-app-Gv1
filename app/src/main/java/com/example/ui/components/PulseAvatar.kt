package com.example.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.AvatarPresets
import com.example.ui.theme.DeepViolet
import com.example.ui.theme.ElectricViolet
import com.example.ui.theme.OutfitFontFamily
import com.example.ui.theme.SoftLavender
import com.example.util.AvatarUtils

@Composable
fun NimBrandEmblem(
    modifier: Modifier = Modifier,
    size: Dp = 136.dp,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(30.dp))
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF2B145F),
                        Color(0xFF120B2B),
                        Color(0xFF070512),
                    )
                )
            )
            .border(
                width = 1.dp,
                color = Color(0xFF3E2A78).copy(alpha = 0.55f),
                shape = RoundedCornerShape(30.dp),
            )
            .padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Canvas(modifier = Modifier.size(size * 0.48f)) {
                val w = this.size.width
                val h = this.size.height

                // Ambient glow behind emblem
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            ElectricViolet.copy(alpha = 0.45f),
                            Color.Transparent,
                        ),
                        center = Offset(w / 2f, h * 0.52f),
                        radius = w * 0.72f,
                    )
                )

                val strokeW = w * 0.19f
                val leftX = w * 0.25f
                val rightX = w * 0.75f
                val topY = h * 0.42f
                val bottomY = h * 0.88f

                val nPath = Path().apply {
                    moveTo(leftX, bottomY)
                    lineTo(leftX, topY)
                    lineTo(rightX, bottomY)
                    lineTo(rightX, topY)
                }

                drawPath(
                    path = nPath,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            SoftLavender,
                            ElectricViolet,
                            DeepViolet,
                        ),
                        start = Offset(leftX, topY),
                        end = Offset(rightX, bottomY),
                    ),
                    style = Stroke(
                        width = strokeW,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )

                // Left & right glowing person heads
                val headRadius = w * 0.105f
                val headY = h * 0.17f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFFE9DDFF), SoftLavender, ElectricViolet),
                        center = Offset(leftX - headRadius * 0.25f, headY - headRadius * 0.25f),
                        radius = headRadius * 1.4f,
                    ),
                    radius = headRadius,
                    center = Offset(leftX, headY),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFFE9DDFF), SoftLavender, ElectricViolet),
                        center = Offset(rightX - headRadius * 0.25f, headY - headRadius * 0.25f),
                        radius = headRadius * 1.4f,
                    ),
                    radius = headRadius,
                    center = Offset(rightX, headY),
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "N I M",
                fontFamily = OutfitFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                letterSpacing = 4.sp,
                color = Color.White,
            )
            Text(
                text = "MEET. CHAT. CONNECT.",
                fontFamily = OutfitFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 6.8.sp,
                letterSpacing = 1.2.sp,
                color = SoftLavender.copy(alpha = 0.9f),
            )
        }
    }
}

@Composable
fun PulseAvatar(
    nickname: String,
    avatarPreset: String,
    avatarBase64: String? = null,
    size: Dp = 52.dp,
    shape: Shape = CircleShape,
    showPulseRing: Boolean = false,
    preferInitialBadge: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val decodedBitmap = remember(avatarBase64) {
        AvatarUtils.decodeBase64ToImageBitmap(avatarBase64)
    }

    val ringScale = if (showPulseRing) {
        val transition = rememberInfiniteTransition(label = "pulse_ring")
        val anim by transition.animateFloat(
            initialValue = 1.0f,
            targetValue = 1.18f,
            animationSpec = infiniteRepeatable(
                animation = tween(1600),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "ring_scale",
        )
        anim
    } else {
        1f
    }

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        if (showPulseRing) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .scale(ringScale)
                    .border(
                        width = 1.5.dp,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                        shape = shape,
                    )
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(shape)
                .border(
                    1.5.dp,
                    if (preferInitialBadge) SoftLavender.copy(alpha = 0.35f) else MaterialTheme.colorScheme.outline,
                    shape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            when {
                decodedBitmap != null -> {
                    Image(
                        bitmap = decodedBitmap,
                        contentDescription = "$nickname avatar",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                !preferInitialBadge && avatarPreset == AvatarPresets.NEBULA -> {
                    Image(
                        painter = painterResource(id = R.drawable.img_avatar_nebula),
                        contentDescription = "$nickname Nebula avatar",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                !preferInitialBadge && avatarPreset == AvatarPresets.SOLARIS -> {
                    Image(
                        painter = painterResource(id = R.drawable.img_avatar_solaris),
                        contentDescription = "$nickname Solaris avatar",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                else -> {
                    val initial = nickname.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "N"
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        Color(0xFF9068FF),
                                        ElectricViolet,
                                        DeepViolet,
                                    )
                                )
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = initial,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun LargePulsePhoto(
    nickname: String,
    avatarPreset: String,
    avatarBase64: String?,
    modifier: Modifier = Modifier,
) {
    val decodedBitmap = remember(avatarBase64) {
        AvatarUtils.decodeBase64ToImageBitmap(avatarBase64)
    }
    val cardShape = RoundedCornerShape(20.dp)

    Box(
        modifier = modifier
            .clip(cardShape)
            .border(1.dp, MaterialTheme.colorScheme.outline, cardShape),
        contentAlignment = Alignment.Center,
    ) {
        when {
            decodedBitmap != null -> {
                Image(
                    bitmap = decodedBitmap,
                    contentDescription = "$nickname profile photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            avatarPreset == AvatarPresets.SOLARIS -> {
                Image(
                    painter = painterResource(id = R.drawable.img_avatar_solaris),
                    contentDescription = "$nickname profile artwork",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            else -> {
                Image(
                    painter = painterResource(id = R.drawable.img_avatar_nebula),
                    contentDescription = "$nickname profile artwork",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.45f),
                        )
                    )
                )
        )
    }
}
