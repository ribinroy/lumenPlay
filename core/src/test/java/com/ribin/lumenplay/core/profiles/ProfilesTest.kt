package com.ribin.lumenplay.core.profiles

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.plex.PlexHome
import com.ribin.lumenplay.core.store.JellyfinConfig
import com.ribin.lumenplay.core.store.JellyfinOverride
import com.ribin.lumenplay.core.store.PlexConfig
import com.ribin.lumenplay.core.store.PlexOverride
import com.ribin.lumenplay.core.store.ProfileOverlay
import com.ribin.lumenplay.core.store.ProfileSecrets
import com.ribin.lumenplay.core.store.StoredServers
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileParsingTest {
    @Test fun plexHomeUsers() {
        val (users, names) = ProfileJson.plexHomeUsers(Fixtures.read("plextv_home_users.json"))
        assertEquals(listOf("u-1", "u-kids", "u-sam"), users.map { it.id })
        assertTrue(users[1].needsPin)
        assertFalse(users[0].needsPin)
        assertTrue(users[0].admin)
        assertEquals("https://plex.tv/users/u-1/avatar?c=1", users[0].avatarUrl)
        assertNull(users[2].avatarUrl) // only https avatars (fetched without a token)
        assertEquals("samr", names["u-sam"])
        // a bare array works too
        assertEquals(1, ProfileJson.plexHomeUsers("""[{"uuid":"x","title":"X"}]""").first.size)
    }

    @Test fun jellyfinPublicUsers() {
        val users = ProfileJson.jellyfinUsers(Fixtures.read("jf_users_public.json"))
        assertEquals(listOf("jf-owner", "jf-sam", "jf-anna"), users.map { it.id })
        assertEquals("/Users/jf-anna/Images/Primary", users[2].avatar?.path)
        assertTrue(users.all { it.kind == ServerKind.JELLYFIN })
    }

    @Test fun cacheRoundTrips() {
        val list = listOf(
            Profile(Profile.OWNER, "Test User", plex = ProfileUser(ServerKind.PLEX, "u-1", "Test User", avatarUrl = "https://a/b")),
            Profile("p:u-kids", "Kids", plex = ProfileUser(ServerKind.PLEX, "u-kids", "Kids", needsPin = true),
                jellyfin = ProfileUser(ServerKind.JELLYFIN, "jf-k", "kids", avatar = com.ribin.lumenplay.core.model.Artwork("/Users/jf-k/Images/Primary", "t"))),
        )
        assertEquals(list, ProfileJson.decode(ProfileJson.encode(list)))
        assertTrue(ProfileJson.decode("not json").isEmpty())
        assertTrue(ProfileJson.decode(null).isEmpty())
    }

    @Test fun secretsRoundTripAndNeverPrint() {
        val s = ProfileSecrets("srv", "acct", "jft", "jfu")
        assertEquals(s, ProfileSecrets.decode(s.encode()))
        assertFalse(s.toString().contains("srv") || s.toString().contains("jft"))
        assertNull(ProfileSecrets.decode("{broken"))
    }

    @Test fun scopedNames() {
        assertEquals("resume.json", ProfileScope.fileName("resume", "json", Profile.OWNER))
        assertEquals("resume.p_u-kids.json", ProfileScope.fileName("resume", "json", "p:u-kids"))
        assertEquals("home_rows", ProfileScope.key("home_rows", Profile.OWNER))
        assertEquals("home_rows@j_a_b", ProfileScope.key("home_rows", "j:a/b"))
    }
}

class ProfileBuilderTest {
    private val parsed = ProfileJson.plexHomeUsers(Fixtures.read("plextv_home_users.json"))
    private val home = parsed.first
    private val names = parsed.second
    private val jfUsers = ProfileJson.jellyfinUsers(Fixtures.read("jf_users_public.json"))
    private val ownerPlex = ProfileUser(ServerKind.PLEX, "u-1", "Test User")
    private val ownerJf = ProfileUser(ServerKind.JELLYFIN, "jf-owner", "tester")

    @Test fun oneUserPerServerIsOneProfileAndNoPicker() {
        // this test setup's reality: one Plex Home user, Jellyfin hides its users (/Users/Public = [])
        val profiles = ProfileBuilder.build(ownerPlex, listOf(home[0]), ownerJf, emptyList())
        assertEquals(1, profiles.size)
        assertFalse(ProfileBuilder.pickerNeeded(profiles))
        val owner = profiles.single()
        assertTrue(owner.isOwner)
        assertEquals(listOf(ServerKind.PLEX, ServerKind.JELLYFIN), owner.kinds)
        assertEquals("https://plex.tv/users/u-1/avatar?c=1", owner.plex?.avatarUrl) // avatar from the Home list
    }

    @Test fun homeUsersPairWithJellyfinUsersByName() {
        val profiles = ProfileBuilder.build(ownerPlex, home, ownerJf, jfUsers, names)
        assertEquals(listOf(Profile.OWNER, "p:u-kids", "p:u-sam", "j:jf-anna"), profiles.map { it.id })
        assertTrue(ProfileBuilder.pickerNeeded(profiles))
        // Plex username "samr" ↔ Jellyfin "SAMR"
        assertEquals("jf-sam", profiles[2].jellyfin?.id)
        assertNull(profiles[1].jellyfin)
        assertTrue(profiles[1].needsPin)
        // Jellyfin-only person
        assertNull(profiles[3].plex)
        assertEquals("Anna", profiles[3].name)
        // the owner's Jellyfin user isn't offered again
        assertTrue(profiles.drop(1).none { it.jellyfin?.id == "jf-owner" })
    }

    @Test fun ownerNeverNeedsItsOwnPin() {
        val protectedOwner = ownerPlex.copy(needsPin = true)
        val profiles = ProfileBuilder.build(protectedOwner, home.map { if (it.id == "u-1") it.copy(needsPin = true) else it }, null, emptyList())
        assertFalse(profiles.first().needsPin)
    }

    @Test fun jellyfinOnlySetup() {
        val profiles = ProfileBuilder.build(null, emptyList(), ownerJf, jfUsers)
        assertEquals(listOf(Profile.OWNER, "j:jf-sam", "j:jf-anna"), profiles.map { it.id })
        assertEquals("tester", profiles[0].name)
        assertTrue(ProfileBuilder.build(null, emptyList(), null, jfUsers).isEmpty())
    }
}

class ProfileOverlayTest {
    private val plex = PlexConfig("http://192.168.1.20:32400", "OWNER-PLEX", "machine-abc", "Home Server", SignedInUser("Owner"))
    private val jf = JellyfinConfig("http://192.168.1.30:8096", "OWNER-JF", "jf-owner", "owner", "server-xyz", "Den")
    private val both = StoredServers(plex, jf)

    @Test fun ownerOrNoOverlayIsTheStoredSignIns() {
        assertSame(both, both.withOverlay(null))
        assertSame(both, both.withOverlay(ProfileOverlay(Profile.OWNER, hidePlex = true)))
        assertEquals(Profile.OWNER, both.profileId)
    }

    @Test fun profileReplacesTokensAndHidesServersItHasNoUserOn() {
        val o = ProfileOverlay(
            "p:u-sam",
            plex = PlexOverride("SAM-SERVER", "SAM-ACCOUNT", SignedInUser("Sam")),
            hideJellyfin = true,
        )
        val s = both.withOverlay(o)
        assertEquals("p:u-sam", s.profileId)
        assertEquals("SAM-SERVER", s.plex?.token)
        assertEquals("SAM-ACCOUNT", s.plex?.plexTvToken)
        assertEquals("Sam", s.plex?.user?.name)
        assertEquals("machine-abc", s.plex?.machineId) // same server
        assertNull(s.jellyfin)
        assertEquals(1, s.sessions.size)
        assertFalse(s.plex.toString().contains("SAM-"))
    }

    @Test fun jellyfinUserReplacesSession() {
        val s = both.withOverlay(ProfileOverlay("j:anna", hidePlex = true, jellyfin = JellyfinOverride("ANNA", "jf-anna", "Anna", "t")))
        assertNull(s.plex)
        assertEquals("jf-anna", s.jellyfin?.toSession()?.userId)
        assertEquals("ANNA", s.jellyfin?.token)
        assertEquals("Den", s.jellyfin?.serverName)
    }

    @Test fun neverLeavesAProfileWithNoServer() {
        val s = StoredServers(plex = plex).withOverlay(ProfileOverlay("j:anna", hidePlex = true))
        assertEquals(plex, s.plex)
    }
}

/** plex.tv Home + Jellyfin public users against MockWebServer: tokens and PINs never in URLs. */
class ProfilesHttpTest {
    @Test fun plexHomeReadsAndSwitch() = runTest {
        val srv = MockWebServer().apply { start() }
        try {
            val home = PlexHome(Fixtures.IDENTITY, plexTv = srv.url("/").toString().trimEnd('/'))
            srv.enqueue(MockResponse().setBody(Fixtures.read("plextv_home_users.json")))
            assertEquals(3, home.users(TOKEN).getOrThrow().first.size)
            val list = srv.takeRequest()
            assertEquals("GET", list.method)
            assertEquals("/api/v2/home/users", list.requestUrl!!.encodedPath)
            assertEquals(TOKEN, list.getHeader("X-Plex-Token"))

            srv.enqueue(MockResponse().setBody(Fixtures.read("plextv_user.json")))
            assertEquals("u-1", home.myUuid(TOKEN).getOrThrow())
            srv.takeRequest()

            srv.enqueue(MockResponse().setBody("""{"uuid":"u-kids","authToken":"KIDS-TOKEN"}"""))
            val ok = home.switchTo(TOKEN, "u-kids", "1234")
            assertEquals(PlexHome.Switch.Ok("KIDS-TOKEN"), ok)
            assertFalse(ok.toString().contains("KIDS-TOKEN"))
            val sw = srv.takeRequest()
            assertEquals("POST", sw.method)
            assertEquals("/api/v2/home/users/u-kids/switch", sw.requestUrl!!.encodedPath)
            assertEquals("pin=1234", sw.body.readUtf8())
            assertFalse(sw.path!!.contains("1234") || sw.path!!.contains(TOKEN))

            srv.enqueue(MockResponse().setResponseCode(401))
            assertEquals(PlexHome.Switch.WrongPin, home.switchTo(TOKEN, "u-kids", "0000"))
            srv.takeRequest()
            srv.enqueue(MockResponse().setResponseCode(500))
            assertTrue(home.switchTo(TOKEN, "u-sam", null) is PlexHome.Switch.Failed)
            srv.takeRequest()

            srv.enqueue(MockResponse().setBody(Fixtures.read("plextv_resources_member.json")))
            assertEquals("MEMBER-SERVER-TOKEN", home.serverToken("KIDS-TOKEN", "machine-abc").getOrThrow())
            val res = srv.takeRequest()
            assertEquals("KIDS-TOKEN", res.getHeader("X-Plex-Token"))
            srv.enqueue(MockResponse().setBody("[]"))
            assertEquals("KIDS-TOKEN", home.serverToken("KIDS-TOKEN", "machine-abc").getOrThrow()) // no resource → user token
        } finally { srv.shutdown() }
    }

    @Test fun jellyfinPublicUsersNeedNoToken() = runTest {
        val srv = MockWebServer().apply { start() }
        try {
            srv.enqueue(MockResponse().setBody(Fixtures.read("jf_users_public.json")))
            val users = JellyfinClient(Fixtures.IDENTITY).publicUsers(srv.url("/").toString()).getOrThrow()
            assertEquals(3, users.size)
            val req = srv.takeRequest()
            assertEquals("GET", req.method)
            assertEquals("/Users/Public", req.requestUrl!!.encodedPath)
            assertNull(req.getHeader("X-Emby-Token"))
        } finally { srv.shutdown() }
    }
}
