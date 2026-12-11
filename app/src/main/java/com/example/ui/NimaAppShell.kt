package com.example.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.WavingHand
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.WavingHand
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.R
import com.example.local.NimaEdition
import com.example.model.UiState
import com.example.nearby.ShortRangeStatus
import com.example.ui.components.HiPopupBanner
import com.example.ui.screens.ConversationScreen
import com.example.ui.screens.HiRequestsScreen
import com.example.ui.screens.MergesScreen
import com.example.ui.screens.NearbyScreen
import com.example.ui.screens.ProfileSetupScreen
import com.example.ui.screens.ProfileTabScreen
import com.example.ui.theme.LocalNimaColors
import com.example.viewmodel.NimaNavEvent
import com.example.viewmodel.NimaViewModel
import kotlinx.coroutines.delay

const val ROUTE_MAIN_SHELL = "main_shell"
const val ROUTE_MERGE_CONVERSATION = "merge/{conversationId}"
const val ROUTE_PROFILE = "profile"

enum class NimaTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
) {
    NEARBY(R.string.tab_nearby, Icons.Rounded.Radar, Icons.Outlined.Radar, "nav_tab_nearby"),
    HI_REQUESTS(R.string.tab_hi_requests, Icons.Rounded.WavingHand, Icons.Outlined.WavingHand, "nav_tab_hi_requests"),
    MERGES(R.string.tab_merges, Icons.Rounded.AutoAwesome, Icons.Outlined.AutoAwesome, "nav_tab_merges"),
}

@Composable
fun NimaAuthenticatedApp(
    viewModel: NimaViewModel,
    edition: NimaEdition = NimaEdition.BASIC_OFFLINE,
    shortRangeStatus: ShortRangeStatus? = null,
    onRefreshRadios: () -> Unit = {},
    onSignedOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val myProfileState by viewModel.myProfileState.collectAsStateWithLifecycle()
    val mySocialState by viewModel.mySocialState.collectAsStateWithLifecycle()
    val actionMessage by viewModel.actionMessage.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(actionMessage) {
        val msg = actionMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearActionMessage()
        }
    }

    LaunchedEffect(edition, shortRangeStatus?.radiosReady) {
        if (edition == NimaEdition.BASIC_OFFLINE && shortRangeStatus != null) {
            if (!shortRangeStatus.radiosReady) {
                delay(1_000L)
            }
            viewModel.syncRadioReadiness(shortRangeStatus.radiosReady)
        }
    }

    when (val profileState = myProfileState) {
        UiState.Loading -> {
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        }
        is UiState.Error -> {
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = profileState.message,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        is UiState.Success -> {
            val profile = profileState.data
            if (profile == null) {
                Scaffold(
                    modifier = modifier.fillMaxSize(),
                    containerColor = MaterialTheme.colorScheme.background,
                    contentWindowInsets = WindowInsets.safeDrawing,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                ) { innerPadding ->
                    ProfileSetupScreen(
                        currentUserId = viewModel.currentUserId,
                        edition = edition,
                        showSignOut = (edition == NimaEdition.PLUS_CLOUD),
                        onSaveProfile = { newProfile, newSocial ->
                            viewModel.saveProfile(newProfile, newSocial)
                        },
                        onSignOut = onSignedOut,
                        modifier = Modifier.padding(innerPadding),
                    )
                }
            } else {
                val social = (mySocialState as? UiState.Success)?.data
                NimaAppNavigator(
                    viewModel = viewModel,
                    edition = edition,
                    shortRangeStatus = shortRangeStatus,
                    onRefreshRadios = onRefreshRadios,
                    myProfile = profile,
                    mySocial = social,
                    snackbarHostState = snackbarHostState,
                    onSignedOut = onSignedOut,
                    modifier = modifier,
                )
            }
        }
    }
}

@Composable
private fun NimaAppNavigator(
    viewModel: NimaViewModel,
    edition: NimaEdition,
    shortRangeStatus: ShortRangeStatus?,
    onRefreshRadios: () -> Unit,
    myProfile: com.example.model.PulseProfile,
    mySocial: com.example.model.SocialInvolvement?,
    snackbarHostState: SnackbarHostState,
    onSignedOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val navController = rememberNavController()
    var selectedTab by rememberSaveable { mutableStateOf(NimaTab.NEARBY) }

    LaunchedEffect(viewModel) {
        viewModel.navEvents.collect { event ->
            when (event) {
                is NimaNavEvent.OpenMerge -> {
                    selectedTab = NimaTab.MERGES
                    navController.navigate("merge/${event.conversationId}") {
                        launchSingleTop = true
                    }
                }
                is NimaNavEvent.ReturnToNearby -> {
                    selectedTab = NimaTab.NEARBY
                    navController.popBackStack(ROUTE_MAIN_SHELL, inclusive = false)
                    event.message?.let { msg ->
                        snackbarHostState.showSnackbar(msg)
                    }
                }
            }
        }
    }

    NavHost(
        navController = navController,
        startDestination = ROUTE_MAIN_SHELL,
        enterTransition = {
            fadeIn(animationSpec = tween(220)) + slideInHorizontally(animationSpec = tween(220)) { it / 8 }
        },
        exitTransition = {
            fadeOut(animationSpec = tween(180)) + slideOutHorizontally(animationSpec = tween(180)) { -it / 10 }
        },
        popEnterTransition = {
            fadeIn(animationSpec = tween(220)) + slideInHorizontally(animationSpec = tween(220)) { -it / 8 }
        },
        popExitTransition = {
            fadeOut(animationSpec = tween(180)) + slideOutHorizontally(animationSpec = tween(180)) { it / 8 }
        },
        modifier = modifier.fillMaxSize(),
    ) {
        composable(ROUTE_MAIN_SHELL) {
            NimaMainShell(
                viewModel = viewModel,
                edition = edition,
                shortRangeStatus = shortRangeStatus,
                onRefreshRadios = onRefreshRadios,
                myProfile = myProfile,
                selectedTab = selectedTab,
                onSelectTab = { selectedTab = it },
                onOpenMerge = { convId ->
                    selectedTab = NimaTab.MERGES
                    navController.navigate("merge/$convId") {
                        launchSingleTop = true
                    }
                },
                onOpenProfile = {
                    navController.navigate(ROUTE_PROFILE) {
                        launchSingleTop = true
                    }
                },
                snackbarHostState = snackbarHostState,
            )
        }

        composable(ROUTE_PROFILE) {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snackbarHostState) },
            ) { innerPadding ->
                ProfileTabScreen(
                    currentUserId = viewModel.currentUserId,
                    edition = edition,
                    showSignOut = (edition == NimaEdition.PLUS_CLOUD),
                    profile = myProfile,
                    social = mySocial,
                    onSaveProfile = { prof, soc ->
                        viewModel.saveProfile(prof, soc) {
                            navController.popBackStack(ROUTE_MAIN_SHELL, inclusive = false)
                        }
                    },
                    onSignOut = onSignedOut,
                    onNavigateBack = {
                        navController.popBackStack(ROUTE_MAIN_SHELL, inclusive = false)
                    },
                    modifier = Modifier.padding(innerPadding),
                )
            }
        }

        composable(
            route = ROUTE_MERGE_CONVERSATION,
            arguments = listOf(navArgument("conversationId") { type = NavType.StringType }),
        ) { backStackEntry ->
            val conversationId = backStackEntry.arguments?.getString("conversationId") ?: ""
            ConversationScreen(
                conversationId = conversationId,
                viewModel = viewModel,
                onNavigateBack = {
                    selectedTab = NimaTab.MERGES
                    navController.popBackStack(ROUTE_MAIN_SHELL, inclusive = false)
                },
            )
        }
    }
}

@Composable
private fun NimaMainShell(
    viewModel: NimaViewModel,
    edition: NimaEdition,
    shortRangeStatus: ShortRangeStatus?,
    onRefreshRadios: () -> Unit,
    myProfile: com.example.model.PulseProfile,
    selectedTab: NimaTab,
    onSelectTab: (NimaTab) -> Unit,
    onOpenMerge: (String) -> Unit,
    onOpenProfile: () -> Unit,
    snackbarHostState: SnackbarHostState,
) {
    val nearbyPulsesState by viewModel.nearbyPulsesState.collectAsStateWithLifecycle()
    val hiRequests by viewModel.visibleHiRequests.collectAsStateWithLifecycle()
    val activeMergesState by viewModel.activeMergesState.collectAsStateWithLifecycle()
    val hasUnreadMerges by viewModel.hasUnreadMerges.collectAsStateWithLifecycle()
    val pendingIncomingCount by viewModel.pendingIncomingCount.collectAsStateWithLifecycle()
    val popupRequest by viewModel.visiblePopupRequest.collectAsStateWithLifecycle()
    val sendingHiToIds by viewModel.sendingHiToIds.collectAsStateWithLifecycle()
    val ghostMode by viewModel.ghostMode.collectAsStateWithLifecycle()
    val nowMillis by viewModel.nowMillis.collectAsStateWithLifecycle()

    val activeMerges = (activeMergesState as? UiState.Success)?.data ?: emptyList()

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NimaBottomNavigationBar(
                        selectedTab = selectedTab,
                        pendingIncomingCount = pendingIncomingCount,
                        hasUnreadMerges = hasUnreadMerges,
                        onSelectTab = onSelectTab,
                    )
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (useRail) {
                    NimaNavigationRail(
                        selectedTab = selectedTab,
                        pendingIncomingCount = pendingIncomingCount,
                        hasUnreadMerges = hasUnreadMerges,
                        onSelectTab = onSelectTab,
                    )
                }

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    val nearbyPulses = (nearbyPulsesState as? UiState.Success)?.data ?: emptyList()
                    AnimatedContent(
                        targetState = selectedTab,
                        transitionSpec = {
                            val forward = targetState.ordinal >= initialState.ordinal
                            val slideOffset = { fullWidth: Int ->
                                if (forward) fullWidth / 10 else -fullWidth / 10
                            }
                            (fadeIn(animationSpec = tween(210)) +
                                slideInHorizontally(animationSpec = tween(210), initialOffsetX = slideOffset))
                                .togetherWith(
                                    fadeOut(animationSpec = tween(170)) +
                                        slideOutHorizontally(
                                            animationSpec = tween(170),
                                            targetOffsetX = { -slideOffset(it) },
                                        )
                                )
                        },
                        label = "nima_tab_transition",
                        modifier = Modifier.fillMaxSize(),
                    ) { tab ->
                        when (tab) {
                            NimaTab.NEARBY -> NearbyScreen(
                                currentUserId = viewModel.currentUserId,
                                edition = edition,
                                shortRangeStatus = shortRangeStatus,
                                onRefreshRadios = onRefreshRadios,
                                myProfile = myProfile,
                                nearbyPulsesState = nearbyPulsesState,
                                hiRequests = hiRequests,
                                activeMerges = activeMerges,
                                sendingHiToIds = sendingHiToIds,
                                ghostMode = ghostMode,
                                nowMillis = nowMillis,
                                onToggleDiscoverable = { viewModel.setDiscoverable(it) },
                                onToggleGhostMode = { viewModel.setGhostMode(it) },
                                onToggleHideFromUser = { target, hidden -> viewModel.setHiddenFromUser(target, hidden) },
                                onSendHi = { viewModel.sendHi(it) },
                                onOpenMerge = onOpenMerge,
                                onOpenProfile = onOpenProfile,
                            )
                            NimaTab.HI_REQUESTS -> HiRequestsScreen(
                                currentUserId = viewModel.currentUserId,
                                hiRequests = hiRequests,
                                nearbyPulses = nearbyPulses,
                                nowMillis = nowMillis,
                                onAccept = { viewModel.acceptHiRequest(it) },
                                onDecline = { viewModel.declineHiRequest(it) },
                                onBan = { viewModel.banHiRequest(it) },
                            )
                            NimaTab.MERGES -> MergesScreen(
                                currentUserId = viewModel.currentUserId,
                                activeMergesState = activeMergesState,
                                nearbyPulses = nearbyPulses,
                                nowMillis = nowMillis,
                                onOpenMerge = onOpenMerge,
                            )
                        }
                    }

                    // Ephemeral floating receiver popup overlay
                    val popupAvatarBase64 = popupRequest?.let { req ->
                        nearbyPulses.firstOrNull { it.userId == req.senderId }?.avatarBase64
                    }
                    HiPopupBanner(
                        request = popupRequest,
                        avatarBase64 = popupAvatarBase64,
                        onAccept = { viewModel.acceptHiRequest(it) },
                        onDecline = { viewModel.declineHiRequest(it) },
                        onBan = { viewModel.banHiRequest(it) },
                        onSwipeDismiss = { viewModel.dismissPopupOnly(it) },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding(),
                    )
                }
            }
        }
    }
}

@Composable
private fun NimaBottomNavigationBar(
    selectedTab: NimaTab,
    pendingIncomingCount: Int,
    hasUnreadMerges: Boolean,
    onSelectTab: (NimaTab) -> Unit,
) {
    val nimaColors = LocalNimaColors.current
    Box {
        NavigationBar(
            containerColor = nimaColors.navBarColor,
            windowInsets = WindowInsets.navigationBars,
            modifier = Modifier.testTag("nima_bottom_nav"),
        ) {
            NimaTab.entries.forEach { tab ->
                val selected = selectedTab == tab
                NavigationBarItem(
                    selected = selected,
                    onClick = { onSelectTab(tab) },
                    icon = {
                        TabIconWithBadge(
                            tab = tab,
                            selected = selected,
                            pendingIncomingCount = pendingIncomingCount,
                            hasUnreadMerges = hasUnreadMerges,
                        )
                    },
                    label = { Text(stringResource(tab.labelRes)) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Color.White,
                        selectedTextColor = Color.White,
                        unselectedIconColor = nimaColors.subtleText,
                        unselectedTextColor = nimaColors.subtleText,
                        indicatorColor = nimaColors.navIndicator,
                    ),
                    modifier = Modifier.testTag(tab.testTag),
                )
            }
        }
        HorizontalDivider(
            color = nimaColors.cardBorder.copy(alpha = 0.6f),
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

@Composable
private fun NimaNavigationRail(
    selectedTab: NimaTab,
    pendingIncomingCount: Int,
    hasUnreadMerges: Boolean,
    onSelectTab: (NimaTab) -> Unit,
) {
    val nimaColors = LocalNimaColors.current
    NavigationRail(
        containerColor = nimaColors.navBarColor,
        modifier = Modifier.testTag("nima_nav_rail"),
    ) {
        NimaTab.entries.forEach { tab ->
            val selected = selectedTab == tab
            NavigationRailItem(
                selected = selected,
                onClick = { onSelectTab(tab) },
                icon = {
                    TabIconWithBadge(
                        tab = tab,
                        selected = selected,
                        pendingIncomingCount = pendingIncomingCount,
                        hasUnreadMerges = hasUnreadMerges,
                    )
                },
                label = { Text(stringResource(tab.labelRes)) },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = Color.White,
                    selectedTextColor = Color.White,
                    unselectedIconColor = nimaColors.subtleText,
                    unselectedTextColor = nimaColors.subtleText,
                    indicatorColor = nimaColors.navIndicator,
                ),
                modifier = Modifier.testTag(tab.testTag),
            )
        }
    }
}

@Composable
private fun TabIconWithBadge(
    tab: NimaTab,
    selected: Boolean,
    pendingIncomingCount: Int,
    hasUnreadMerges: Boolean,
) {
    val nimaColors = LocalNimaColors.current
    val icon = if (selected) tab.selectedIcon else tab.unselectedIcon
    val label = stringResource(tab.labelRes)

    when (tab) {
        NimaTab.HI_REQUESTS -> {
            BadgedBox(
                badge = {
                    if (pendingIncomingCount > 0) {
                        Badge(containerColor = MaterialTheme.colorScheme.primary) {
                            Text(pendingIncomingCount.toString(), color = Color.White)
                        }
                    }
                }
            ) {
                Icon(imageVector = icon, contentDescription = label)
            }
        }
        NimaTab.MERGES -> {
            BadgedBox(
                badge = {
                    if (hasUnreadMerges) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(nimaColors.unreadGreen)
                                .testTag("merges_tab_unread_dot")
                        )
                    }
                }
            ) {
                Icon(imageVector = icon, contentDescription = label)
            }
        }
        else -> {
            Icon(imageVector = icon, contentDescription = label)
        }
    }
}
