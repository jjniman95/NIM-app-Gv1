package com.example

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.AuthScreen
import com.example.local.LocalIdentityStore
import com.example.local.NimaEdition
import com.example.local.NimaLocalDatabase
import com.example.nearby.ShortRangeTransportManager
import com.example.service.FirebasePulseService
import com.example.service.LocalPulseService
import com.example.ui.NimaAuthenticatedApp
import com.example.ui.components.NimBrandEmblem
import com.example.ui.theme.LocalNimaColors
import com.example.ui.theme.NimaTheme
import com.example.viewmodel.NimaViewModel
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

class MainActivity : ComponentActivity() {
    private val shortRangeTransport: ShortRangeTransportManager by lazy {
        ShortRangeTransportManager(applicationContext)
    }

    private val radioStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            shortRangeTransport.refreshRadioAvailability()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Restrict screenshots, screen recordings, and Recent Apps preview thumbnails
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        enableEdgeToEdge()

        // Ensure cold launch / restart after clearing from Recents begins with Discovery OFF
        if (savedInstanceState == null && !coldStartResetDone) {
            coldStartResetDone = true
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    NimaLocalDatabase.getInstance(applicationContext)
                        .dao()
                        .clearAllDiscoverable()
                } catch (_: Exception) {
                }
            }
        }

        try {
            startService(Intent(this, com.example.nearby.NimaCleanupService::class.java))
        } catch (_: Exception) {
        }

        val filter = IntentFilter().apply {
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(
            this,
            radioStateReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        setContent {
            NimaTheme {
                NimaAppRoot(shortRangeTransport = shortRangeTransport)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        shortRangeTransport.refreshRadioAvailability()
        try {
            val adapter = NfcAdapter.getDefaultAdapter(this)
            adapter?.enableReaderMode(
                this,
                { tag -> shortRangeTransport.handleNfcTag(tag) },
                NfcAdapter.FLAG_READER_NFC_A or
                    NfcAdapter.FLAG_READER_NFC_B or
                    NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK,
                null,
            )
        } catch (_: Exception) {
            // NFC hardware optional on device
        }
    }

    override fun onPause() {
        try {
            NfcAdapter.getDefaultAdapter(this)?.disableReaderMode(this)
        } catch (_: Exception) {
            // Ignore when NFC is unavailable
        }
        super.onPause()
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(radioStateReceiver)
        } catch (_: Exception) {
            // Receiver already unregistered
        }
        shortRangeTransport.stop()
        super.onDestroy()
    }

    private companion object {
        @Volatile
        private var coldStartResetDone = false
    }
}

@Composable
fun NimaAppRoot(
    shortRangeTransport: ShortRangeTransportManager,
) {
    val context = LocalContext.current
    val identityStore = remember(context) { LocalIdentityStore(context.applicationContext) }
    val edition by identityStore.editionFlow.collectAsStateWithLifecycle(
        initialValue = NimaEdition.BASIC_OFFLINE
    )

    when (edition) {
        NimaEdition.BASIC_OFFLINE -> {
            NimaBasicOfflineRoot(
                identityStore = identityStore,
                shortRangeTransport = shortRangeTransport,
            )
        }
        NimaEdition.PLUS_CLOUD -> {
            // Reserved for future Paid Plus internet-connected version
            NimaPlusCloudRoot()
        }
    }
}

@Composable
private fun NimaBasicOfflineRoot(
    identityStore: LocalIdentityStore,
    shortRangeTransport: ShortRangeTransportManager,
) {
    val context = LocalContext.current
    var localUid by remember { mutableStateOf<String?>(null) }
    val shortRangeStatus by shortRangeTransport.status.collectAsStateWithLifecycle()

    LaunchedEffect(identityStore) {
        localUid = identityStore.getOrCreateLocalUserId()
    }

    val uid = localUid
    if (uid == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        }
        return
    }

    key(uid) {
        val viewModel: NimaViewModel = viewModel(
            key = "basic_$uid",
            factory = viewModelFactory {
                initializer {
                    val app = checkNotNull(this[APPLICATION_KEY]) {
                        "APPLICATION_KEY missing from CreationExtras"
                    }
                    val localDb = NimaLocalDatabase.getInstance(app)
                    val pulseService = LocalPulseService(
                        dao = localDb.dao(),
                        transport = shortRangeTransport,
                        localUserId = uid,
                    )
                    NimaViewModel(pulseService = pulseService, currentUserId = uid)
                }
            }
        )

        NimaAuthenticatedApp(
            viewModel = viewModel,
            edition = NimaEdition.BASIC_OFFLINE,
            shortRangeStatus = shortRangeStatus,
            onRefreshRadios = { shortRangeTransport.refreshRadioAvailability() },
            onSignedOut = {},
        )
    }
}

@Composable
private fun NimaPlusCloudRoot() {
    val context = LocalContext.current
    val isFirebaseReady = remember(context) {
        try {
            FirebaseApp.getApps(context).isNotEmpty() || FirebaseApp.initializeApp(context) != null
        } catch (_: Exception) {
            false
        }
    }

    if (!isFirebaseReady) {
        FirebaseConfigMissingScreen()
        return
    }

    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose {
            Firebase.auth.removeAuthStateListener(listener)
        }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(
            onAuthSuccess = {
                currentUser = Firebase.auth.currentUser
            }
        )
    } else {
        val uid = user.uid
        key(uid) {
            val viewModel: NimaViewModel = viewModel(
                key = "plus_$uid",
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY]) {
                            "APPLICATION_KEY missing from CreationExtras"
                        }
                        val databaseId = app.getString(R.string.firestore_database_id)
                        val db = FirebaseFirestore.getInstance(databaseId)
                        val pulseService = FirebasePulseService(db)
                        NimaViewModel(pulseService = pulseService, currentUserId = uid)
                    }
                }
            )

            NimaAuthenticatedApp(
                viewModel = viewModel,
                edition = NimaEdition.PLUS_CLOUD,
                shortRangeStatus = null,
                onRefreshRadios = {},
                onSignedOut = {
                    currentUser = Firebase.auth.currentUser
                },
            )
        }
    }
}

@Composable
private fun FirebaseConfigMissingScreen() {
    val nimaColors = LocalNimaColors.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 24.dp)
            .testTag("firebase_missing_screen"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            NimBrandEmblem(size = 112.dp)

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, nimaColors.cardBorder, RoundedCornerShape(22.dp)),
            ) {
                Column(
                    modifier = Modifier.padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CloudOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(36.dp),
                    )
                    Text(
                        text = stringResource(R.string.firebase_missing_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = stringResource(R.string.firebase_missing_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = nimaColors.subtleText,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.firebase_missing_steps),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }
            }
        }
    }
}
