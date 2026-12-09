package com.example.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddAPhoto
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Cake
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.core.content.ContextCompat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.CredentialManager
import com.example.auth.signOutUser
import com.example.local.NimaEdition
import com.example.model.AvatarPresets
import com.example.model.PulseProfile
import com.example.model.SocialInvolvement
import com.example.ui.theme.LocalNimaColors
import com.example.ui.theme.MergeGreen
import com.example.util.AvatarUtils
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val SUGGESTED_INTERESTS = listOf(
    "☕ Coffee",
    "🎵 Music",
    "🍕 Food",
    "✈️ Travel",
    "🎬 Movies",
    "📚 Books",
    "💪 Fitness",
    "🎮 Gaming",
)

private val GENDER_OPTIONS = listOf("Male", "Female", "Prefer not to say")

private class FrontCameraTakePicture : ActivityResultContracts.TakePicture() {
    override fun createIntent(context: Context, input: Uri): Intent {
        return super.createIntent(context, input).apply {
            putExtra("android.intent.extras.CAMERA_FACING", 1)
            putExtra("android.intent.extras.LENS_FACING_FRONT", 1)
            putExtra("android.intent.extra.USE_FRONT_CAMERA", true)
        }
    }
}

@Composable
fun ProfileSetupScreen(
    currentUserId: String,
    edition: NimaEdition = NimaEdition.BASIC_OFFLINE,
    showSignOut: Boolean = false,
    onSaveProfile: (PulseProfile, SocialInvolvement) -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        ProfileEditorContent(
            currentUserId = currentUserId,
            edition = edition,
            showSignOut = showSignOut,
            existingProfile = null,
            existingSocial = null,
            isOnboarding = true,
            onSave = onSaveProfile,
            onSignOut = onSignOut,
            onNavigateBack = null,
            modifier = Modifier.widthIn(max = 580.dp),
        )
    }
}

@Composable
fun ProfileTabScreen(
    currentUserId: String,
    edition: NimaEdition = NimaEdition.BASIC_OFFLINE,
    showSignOut: Boolean = false,
    profile: PulseProfile?,
    social: SocialInvolvement?,
    onSaveProfile: (PulseProfile, SocialInvolvement) -> Unit,
    onSignOut: () -> Unit,
    onNavigateBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (onNavigateBack != null) {
        BackHandler {
            onNavigateBack()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        ProfileEditorContent(
            currentUserId = currentUserId,
            edition = edition,
            showSignOut = showSignOut,
            existingProfile = profile,
            existingSocial = social,
            isOnboarding = false,
            onSave = onSaveProfile,
            onSignOut = onSignOut,
            onNavigateBack = onNavigateBack,
            modifier = Modifier.widthIn(max = 580.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun ProfileEditorContent(
    currentUserId: String,
    edition: NimaEdition,
    showSignOut: Boolean,
    existingProfile: PulseProfile?,
    existingSocial: SocialInvolvement?,
    isOnboarding: Boolean,
    onSave: (PulseProfile, SocialInvolvement) -> Unit,
    onSignOut: () -> Unit,
    onNavigateBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context, showSignOut) {
        if (showSignOut) CredentialManager.create(context) else null
    }
    val nimaColors = LocalNimaColors.current

    var nickname by remember(existingProfile?.nickname) {
        mutableStateOf(existingProfile?.nickname ?: "")
    }
    var bio by remember(existingProfile?.bio) {
        mutableStateOf(existingProfile?.bio ?: "")
    }
    var ageFloat by remember(existingProfile?.age) {
        mutableFloatStateOf((existingProfile?.age?.toFloat() ?: 18f).coerceIn(14f, 99f))
    }
    var gender by remember(existingProfile?.gender) {
        mutableStateOf(existingProfile?.gender?.takeIf { it.isNotBlank() } ?: "Prefer not to say")
    }
    var vibeZone by remember(existingProfile?.vibeZone) {
        mutableStateOf(existingProfile?.vibeZone ?: "")
    }
    var discoverable by remember(existingProfile?.discoverable) {
        mutableStateOf(existingProfile?.discoverable ?: true)
    }
    var avatarPreset by remember(existingProfile?.avatarPreset) {
        mutableStateOf(existingProfile?.avatarPreset ?: AvatarPresets.NEBULA)
    }
    var avatarBase64 by remember(existingProfile?.avatarBase64) {
        mutableStateOf(existingProfile?.avatarBase64)
    }
    val selectedInterests = remember(existingProfile?.interests) {
        mutableStateListOf<String>().apply {
            addAll(existingProfile?.interests ?: emptyList())
        }
    }
    var customInterest by remember { mutableStateOf("") }
    var showCustomInterestField by remember { mutableStateOf(false) }

    // Social Involvement (stored privately until user accepts a request in Merge)
    var instagram by remember(existingSocial?.instagram) {
        mutableStateOf(existingSocial?.instagram ?: "")
    }
    var xHandle by remember(existingSocial?.xHandle) {
        mutableStateOf(existingSocial?.xHandle ?: "")
    }
    var linkedin by remember(existingSocial?.linkedin) {
        mutableStateOf(existingSocial?.linkedin ?: "")
    }
    var phone by remember(existingSocial?.phone) {
        mutableStateOf(existingSocial?.phone ?: "")
    }
    var socialNote by remember(existingSocial?.note) {
        mutableStateOf(existingSocial?.note ?: "")
    }
    var showSocialSection by remember(isOnboarding) { mutableStateOf(!isOnboarding) }

    var showPhotoSourceSheet by remember { mutableStateOf(false) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var isProcessingPhoto by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val decodedBitmap = remember(avatarBase64) {
        AvatarUtils.decodeBase64ToImageBitmap(avatarBase64)
    }

    fun processSelectedUri(uri: Uri) {
        isProcessingPhoto = true
        scope.launch {
            val encoded = AvatarUtils.encodeUriToBase64(context, uri)
            if (encoded != null) {
                avatarBase64 = encoded
                avatarPreset = AvatarPresets.PHOTO
                validationError = null
            } else {
                validationError = "Could not process selected photo. Try a smaller image."
            }
            isProcessingPhoto = false
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri ->
            if (uri != null) {
                processSelectedUri(uri)
            }
        }
    )

    val frontCameraLauncher = rememberLauncherForActivityResult(
        contract = FrontCameraTakePicture(),
        onResult = { success ->
            val capturedUri = pendingCameraUri
            pendingCameraUri = null
            if (success && capturedUri != null) {
                processSelectedUri(capturedUri)
            }
        }
    )

    fun launchFrontCamera() {
        val tempUri = AvatarUtils.createTempCameraUri(context)
        pendingCameraUri = tempUri
        frontCameraLauncher.launch(tempUri)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { granted ->
            if (granted) {
                launchFrontCamera()
            } else {
                validationError = "Camera permission is required to take a selfie."
            }
        }
    )

    if (showPhotoSourceSheet) {
        ModalBottomSheet(
            onDismissRequest = { showPhotoSourceSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Select Profile Picture *",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
                Text(
                    text = "Take a selfie with the front camera or pick a photo from your gallery.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = nimaColors.subtleText,
                )
                Spacer(modifier = Modifier.height(2.dp))

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable {
                            showPhotoSourceSheet = false
                            val hasCameraPermission = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.CAMERA,
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasCameraPermission) {
                                launchFrontCamera()
                            } else {
                                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            }
                        }
                        .testTag("pick_avatar_camera_option"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .padding(horizontal = 18.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CameraAlt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Take Selfie (Front Camera)",
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                            )
                            Text(
                                text = "Opens camera in selfie mode",
                                style = MaterialTheme.typography.bodySmall,
                                color = nimaColors.subtleText,
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, nimaColors.cardBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable {
                            showPhotoSourceSheet = false
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                        .testTag("pick_avatar_gallery_option"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .padding(horizontal = 18.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PhotoLibrary,
                            contentDescription = null,
                            tint = nimaColors.softLavender,
                            modifier = Modifier.size(24.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Choose from Gallery",
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                            )
                            Text(
                                text = "Select a photo from your device",
                                style = MaterialTheme.typography.bodySmall,
                                color = nimaColors.subtleText,
                            )
                        }
                    }
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Top Header Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onNavigateBack != null) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier.testTag("profile_back_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White,
                    )
                }
            }
            Text(
                text = if (isOnboarding) "Create Profile" else "Profile",
                style = MaterialTheme.typography.headlineSmall,
                color = Color.White,
                modifier = Modifier.weight(1f),
            )
            if (showSignOut && credentialManager != null) {
                IconButton(
                    onClick = {
                        signOutUser(credentialManager, scope) {
                            onSignOut()
                        }
                    },
                    modifier = Modifier.testTag("sign_out_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Logout,
                        contentDescription = "Sign out",
                        tint = nimaColors.subtleText,
                    )
                }
            }
        }

        // Centered Avatar + Camera Badge + Headline matching screenshot
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(100.dp)
                    .clickable(enabled = !isProcessingPhoto) {
                        showPhotoSourceSheet = true
                    }
                    .testTag("pick_avatar_photo_button"),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(94.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .border(
                            width = 2.dp,
                            color = if (avatarBase64.isNullOrBlank()) nimaColors.mergeCoral else nimaColors.softLavender,
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isProcessingPhoto) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(28.dp),
                        )
                    } else if (decodedBitmap != null) {
                        Image(
                            bitmap = decodedBitmap,
                            contentDescription = "Selected profile picture",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Person,
                            contentDescription = "Default profile icon",
                            tint = Color.White,
                            modifier = Modifier.size(48.dp),
                        )
                    }
                }

                // Small camera badge at bottom-right
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .border(2.5.dp, MaterialTheme.colorScheme.background, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CameraAlt,
                        contentDescription = "Change photo",
                        tint = Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = if (isOnboarding) "Create Your Profile" else "Update Your Profile",
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White,
                textAlign = TextAlign.Center,
            )
            Text(
                text = if (isOnboarding) {
                    "Profile picture, name, and age are required to continue."
                } else {
                    "Ending a Merge never deletes your profile."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = nimaColors.subtleText,
                textAlign = TextAlign.Center,
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = !isProcessingPhoto) {
                        showPhotoSourceSheet = true
                    }
                    .minimumInteractiveComponentSize()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.AddAPhoto,
                    contentDescription = null,
                    tint = nimaColors.softLavender,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = if (avatarBase64 != null) "Change Profile Picture *" else "Add Profile Picture *",
                    style = MaterialTheme.typography.titleMedium,
                    color = nimaColors.softLavender,
                )
            }
        }

        // Nickname + Bio Card (underlined inputs matching screenshot)
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, nimaColors.cardBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val fieldColors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedIndicatorColor = MaterialTheme.colorScheme.primary,
                    unfocusedIndicatorColor = nimaColors.mutedText.copy(alpha = 0.65f),
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedLabelColor = nimaColors.softLavender,
                    unfocusedLabelColor = nimaColors.subtleText,
                    focusedLeadingIconColor = nimaColors.softLavender,
                    unfocusedLeadingIconColor = nimaColors.subtleText,
                )

                TextField(
                    value = nickname,
                    onValueChange = { if (it.length <= 30) nickname = it },
                    label = { Text("Nickname *") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Badge,
                            contentDescription = null,
                        )
                    },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("profile_nickname_input"),
                )

                TextField(
                    value = bio,
                    onValueChange = { if (it.length <= 240) bio = it },
                    label = { Text("Bio") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Notes,
                            contentDescription = null,
                        )
                    },
                    minLines = 2,
                    maxLines = 4,
                    colors = fieldColors,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("profile_bio_input"),
                )

                if (!isOnboarding) {
                    TextField(
                        value = vibeZone,
                        onValueChange = { if (it.length <= 40) vibeZone = it },
                        label = { Text("Current Spot (optional)") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_zone_input"),
                    )
                }
            }
        }

        // Age Section + Slider + Stepper Card
        Text(
            text = "Age *",
            style = MaterialTheme.typography.titleLarge,
            color = Color.White,
        )
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, nimaColors.cardBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Cake,
                    contentDescription = "Age",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Slider(
                    value = ageFloat,
                    onValueChange = { ageFloat = it },
                    valueRange = 14f..99f,
                    colors = SliderDefaults.colors(
                        thumbColor = nimaColors.softLavender,
                        activeTrackColor = nimaColors.softLavender.copy(alpha = 0.7f),
                        inactiveTrackColor = nimaColors.mutedText.copy(alpha = 0.28f),
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("profile_age_slider"),
                )
                IconButton(
                    onClick = {
                        val current = ageFloat.roundToInt()
                        if (current > 14) ageFloat = (current - 1).toFloat()
                    },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Remove,
                        contentDescription = "Decrease age",
                        tint = nimaColors.subtleText,
                    )
                }
                Text(
                    text = ageFloat.roundToInt().toString(),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
                IconButton(
                    onClick = {
                        val current = ageFloat.roundToInt()
                        if (current < 99) ageFloat = (current + 1).toFloat()
                    },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Increase age",
                        tint = nimaColors.subtleText,
                    )
                }
            }
        }

        // Gender Section + Radio Card
        Text(
            text = "Gender",
            style = MaterialTheme.typography.titleLarge,
            color = Color.White,
        )
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, nimaColors.cardBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp)) {
                GENDER_OPTIONS.forEach { option ->
                    val selected = gender == option
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { gender = option }
                            .minimumInteractiveComponentSize()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = { gender = option },
                            colors = RadioButtonDefaults.colors(
                                selectedColor = nimaColors.softLavender,
                                unselectedColor = nimaColors.subtleText,
                            ),
                        )
                        Text(
                            text = option,
                            style = MaterialTheme.typography.bodyLarge,
                            color = Color.White,
                        )
                    }
                }
            }
        }

        // Interests Section + Emoji Pill Card
        Text(
            text = "Interests",
            style = MaterialTheme.typography.titleLarge,
            color = Color.White,
        )
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, nimaColors.cardBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    (SUGGESTED_INTERESTS + selectedInterests).distinct().forEach { tag ->
                        val isSelected = selectedInterests.contains(tag)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) {
                                nimaColors.navIndicator
                            } else {
                                Color(0xFF0E1424)
                            },
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    nimaColors.cardBorder
                                }
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    if (isSelected) {
                                        selectedInterests.remove(tag)
                                    } else if (selectedInterests.size < 8) {
                                        selectedInterests.add(tag)
                                    }
                                },
                        ) {
                            Text(
                                text = tag,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isSelected) Color.White else nimaColors.subtleText,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF0E1424),
                        border = BorderStroke(1.dp, nimaColors.cardBorder),
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { showCustomInterestField = !showCustomInterestField },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "Add custom interest",
                                tint = nimaColors.softLavender,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "Custom",
                                style = MaterialTheme.typography.labelLarge,
                                color = nimaColors.softLavender,
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = showCustomInterestField) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = customInterest,
                            onValueChange = { if (it.length <= 32) customInterest = it },
                            label = { Text("Custom interest") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                val cleaned = customInterest.trim()
                                if (cleaned.isNotEmpty() && selectedInterests.size < 8 && !selectedInterests.contains(cleaned)) {
                                    selectedInterests.add(cleaned)
                                    customInterest = ""
                                }
                            },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Add interest", tint = Color.White)
                        }
                    }
                }
            }
        }

        // Discoverable Nearby toggle (always visible in edit, clean toggle during onboarding)
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, nimaColors.cardBorder),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .clickable { discoverable = !discoverable },
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Radar,
                    contentDescription = null,
                    tint = if (discoverable) MaterialTheme.colorScheme.primary else nimaColors.mutedText,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Discoverable Nearby",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                    )
                    Text(
                        text = if (discoverable) "Appear on nearby NIM radar" else "Hidden from radar",
                        style = MaterialTheme.typography.bodySmall,
                        color = nimaColors.subtleText,
                    )
                }
                Switch(
                    checked = discoverable,
                    onCheckedChange = { discoverable = it },
                    modifier = Modifier.testTag("profile_discoverable_switch"),
                )
            }
        }

        // Social Involvement (Private until accepted in Merge)
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, nimaColors.cardBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showSocialSection = !showSocialSection }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Social Involvement (Private)",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                        )
                        Text(
                            text = "Shared only if you accept a Social request in Merge.",
                            style = MaterialTheme.typography.bodySmall,
                            color = nimaColors.subtleText,
                        )
                    }
                    Icon(
                        imageVector = if (showSocialSection) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (showSocialSection) "Collapse social fields" else "Expand social fields",
                        tint = nimaColors.subtleText,
                    )
                }

                AnimatedVisibility(visible = showSocialSection) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        HorizontalDivider(color = nimaColors.cardBorder)
                        OutlinedTextField(
                            value = instagram,
                            onValueChange = { if (it.length <= 60) instagram = it },
                            label = { Text("Instagram") },
                            placeholder = { Text("@handle") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = xHandle,
                            onValueChange = { if (it.length <= 60) xHandle = it },
                            label = { Text("X / Twitter") },
                            placeholder = { Text("@handle") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = linkedin,
                            onValueChange = { if (it.length <= 100) linkedin = it },
                            label = { Text("LinkedIn / Website") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = phone,
                            onValueChange = { if (it.length <= 40) phone = it },
                            label = { Text("Phone / WhatsApp") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = socialNote,
                            onValueChange = { if (it.length <= 160) socialNote = it },
                            label = { Text("Quick note") },
                            placeholder = { Text("e.g. Let's grab coffee sometime!") },
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, nimaColors.cardBorder),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("edition_status_card"),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (edition == NimaEdition.BASIC_OFFLINE) {
                            "NIM Basic · Offline Edition"
                        } else {
                            "NIM Plus · Cloud Edition"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MergeGreen.copy(alpha = 0.16f),
                    ) {
                        Text(
                            text = if (edition == NimaEdition.BASIC_OFFLINE) "OFFLINE" else "PLUS",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MergeGreen,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                Text(
                    text = if (edition == NimaEdition.BASIC_OFFLINE) {
                        "Uses local phone storage and short-range Wi-Fi, Bluetooth & NFC with no internet needed. Internet cloud sync is reserved for the future Paid Plus version."
                    } else {
                        "Connected via cloud internet sync."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = nimaColors.subtleText,
                )
            }
        }

        if (validationError != null) {
            Text(
                text = validationError ?: "",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }

        // Primary Violet CTA matching "-> Next" screenshot
        Button(
            onClick = {
                val trimmedName = nickname.trim()
                val parsedAge = ageFloat.roundToInt().toLong()
                if (avatarBase64.isNullOrBlank()) {
                    validationError = "Please add a profile picture using the front camera or gallery."
                    return@Button
                }
                if (trimmedName.length < 2) {
                    validationError = "Please enter a name of at least 2 characters."
                    return@Button
                }
                if (parsedAge !in 14L..99L) {
                    validationError = "Please select a valid age between 14 and 99."
                    return@Button
                }
                validationError = null
                isSaving = true
                val newProfile = PulseProfile(
                    id = currentUserId,
                    userId = currentUserId,
                    nickname = trimmedName,
                    bio = bio.trim().takeIf { it.isNotEmpty() },
                    age = parsedAge,
                    gender = gender.trim().takeIf { it.isNotEmpty() },
                    interests = selectedInterests.toList(),
                    avatarPreset = avatarPreset,
                    avatarBase64 = avatarBase64,
                    vibeZone = vibeZone.trim().takeIf { it.isNotEmpty() },
                    discoverable = discoverable,
                    hiddenFromUids = existingProfile?.hiddenFromUids ?: emptyList(),
                )
                val newSocial = SocialInvolvement(
                    id = "social",
                    userId = currentUserId,
                    instagram = instagram.trim().takeIf { it.isNotEmpty() },
                    xHandle = xHandle.trim().takeIf { it.isNotEmpty() },
                    linkedin = linkedin.trim().takeIf { it.isNotEmpty() },
                    phone = phone.trim().takeIf { it.isNotEmpty() },
                    note = socialNote.trim().takeIf { it.isNotEmpty() },
                )
                onSave(newProfile, newSocial)
                isSaving = false
            },
            enabled = !isSaving,
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = Color.White,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .testTag("save_profile_button"),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.size(10.dp))
            Text(
                text = if (isOnboarding) "Next" else "Save Changes",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
            )
        }
    }
}
