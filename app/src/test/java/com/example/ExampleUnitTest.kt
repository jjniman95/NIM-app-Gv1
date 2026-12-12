package com.example

import com.example.local.NimaEdition
import com.example.model.HiRequest
import com.example.model.HiRequestStatus
import com.example.model.NimaConstants
import com.example.model.PulseProfile
import com.example.model.SharedAboutCardData
import com.example.nearby.NearbyMeshProtocol
import com.example.service.LocalPulseService
import com.google.firebase.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

class ExampleUnitTest {
    @Test
    fun hiRequest_banLastsTenMinutes_declinedHasNoCooldown() {
        val banTimeMs = 1_700_000_000_000L
        val bannedReq = HiRequest(
            id = "req_1",
            senderId = "u1",
            receiverId = "u2",
            status = HiRequestStatus.BANNED.raw,
            createdAt = Timestamp(Date(banTimeMs - 10_000L)),
            updatedAt = Timestamp(Date(banTimeMs)),
        )
        assertEquals(NimaConstants.BAN_DURATION_MS, bannedReq.banRemainingMillis(banTimeMs))
        assertEquals(60_000L, bannedReq.banRemainingMillis(banTimeMs + 9 * 60_000L))
        assertEquals(0L, bannedReq.banRemainingMillis(banTimeMs + NimaConstants.BAN_DURATION_MS))

        val declinedReq = bannedReq.copy(status = HiRequestStatus.DECLINED.raw)
        assertEquals(0L, declinedReq.banRemainingMillis(banTimeMs + 1_000L))
    }

    @Test
    fun pulseProfile_defaultsInvisibleAndEmptyHiddenList() {
        val defaultProfile = PulseProfile(userId = "u1", nickname = "Alice")
        assertFalse(defaultProfile.discoverable)
        assertTrue(defaultProfile.hiddenFromUids.isEmpty())

        val hiddenProfile = defaultProfile.copy(hiddenFromUids = listOf("u2"))
        assertTrue(hiddenProfile.hiddenFromUids.contains("u2"))
    }

    @Test
    fun sharedAboutCardData_allowsMinimumAge14AndRejectsUnder14() {
        val age14 = SharedAboutCardData.fromMap(mapOf("nickname" to "Sam", "age" to 14))
        assertEquals(14, age14?.age)

        val age13 = SharedAboutCardData.fromMap(mapOf("nickname" to "Sam", "age" to 13))
        assertNull(age13?.age)
    }

    @Test
    fun nimaEdition_defaultsToBasicOffline() {
        assertEquals(NimaEdition.BASIC_OFFLINE, NimaEdition.fromRaw(null))
        assertEquals(NimaEdition.PLUS_CLOUD, NimaEdition.fromRaw("plus"))
    }

    @Test
    fun nearbyEndpointName_roundTripsVisibleAndGhostSafely() {
        val encodedVisible = NearbyMeshProtocol.encodeEndpointName("nim_abc123", true, "Ali|ce")
        val decodedVisible = NearbyMeshProtocol.parseEndpointName(encodedVisible)
        assertNotNull(decodedVisible)
        assertEquals("nim_abc123", decodedVisible?.userId)
        assertTrue(decodedVisible?.visible == true)
        assertEquals("Ali ce", decodedVisible?.nickname)

        val encodedGhost = NearbyMeshProtocol.encodeEndpointName("nim_xyz789", false, " ")
        val decodedGhost = NearbyMeshProtocol.parseEndpointName(encodedGhost)
        assertNotNull(decodedGhost)
        assertEquals("nim_xyz789", decodedGhost?.userId)
        assertFalse(decodedGhost?.visible == true)
        assertEquals("Pulse", decodedGhost?.nickname)

        assertNull(NearbyMeshProtocol.parseEndpointName("OTHER_DEVICE"))
    }

    @Test
    fun nearbyConnectionArbitration_avoidsSimultaneousCollisionsAndSupportsFallback() {
        // Smaller UID initiates immediately; larger UID waits until fallback timeout
        assertTrue(
            NearbyMeshProtocol.shouldInitiateConnection(
                myUid = "nim_001",
                iAmVisible = true,
                remoteUid = "nim_002",
                remoteVisible = true,
                elapsedSinceDiscoveredMs = 0L,
            )
        )
        assertFalse(
            NearbyMeshProtocol.shouldInitiateConnection(
                myUid = "nim_002",
                iAmVisible = true,
                remoteUid = "nim_001",
                remoteVisible = true,
                elapsedSinceDiscoveredMs = 1_000L,
            )
        )
        assertTrue(
            NearbyMeshProtocol.shouldInitiateConnection(
                myUid = "nim_002",
                iAmVisible = true,
                remoteUid = "nim_001",
                remoteVisible = true,
                elapsedSinceDiscoveredMs = 2_200L,
            )
        )

        // Ghost scanner always initiates toward a visible advertiser
        assertTrue(
            NearbyMeshProtocol.shouldInitiateConnection(
                myUid = "nim_zzz",
                iAmVisible = false,
                remoteUid = "nim_aaa",
                remoteVisible = true,
                elapsedSinceDiscoveredMs = 0L,
            )
        )
    }

    @Test
    fun mutualHiTieBreaker_selectsSingleDeterministicAcceptor() {
        assertTrue(LocalPulseService.shouldAutoResolveMutualHi("nim_aaa", "nim_bbb"))
        assertFalse(LocalPulseService.shouldAutoResolveMutualHi("nim_bbb", "nim_aaa"))
        assertFalse(LocalPulseService.shouldAutoResolveMutualHi("nim_aaa", "nim_aaa"))
    }
}


