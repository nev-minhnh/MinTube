package com.hhst.youtubelite.data.media

import com.liskovsoft.youtubeapi.videoinfo.V2.Account
import com.liskovsoft.youtubeapi.videoinfo.V2.WebSession
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Web-session identity (MSC v1.0.1): no OAuth tokens, cookies persisted in the encrypted store. */
class MediaSessionTest {

    private lateinit var store: MemoryAuthStore

    @Before fun setUp() {
        store = MemoryAuthStore()
        MediaSession.initialize(store)
    }
    @After fun tearDown() {
        MediaSession.initialize(MemoryAuthStore())
    }

    private val cookies = "SID=sid; SAPISID=sapisid; __Secure-3PAPISID=sapisid"
    private fun web(index: Int = 0) = WebSession(cookies, index)
    private fun accounts() = listOf(
        Account("owner", "Owner", "owner@example.com", "https://photo/owner", selected = true, disabled = false, pageId = null),
        Account("brand", "Brand", null, "", selected = false, disabled = false, pageId = "brand-page"))
    private fun signIn(list: List<Account> = accounts()) = MediaSession.installForTests(web(), list)

    @Test fun startsAnonymousWithoutPersistedState() {
        assertFalse(MediaSession.signedIn())
        assertTrue(MediaSession.accounts().isEmpty())
        assertNull(MediaSession.snapshot().webSession)
    }

    @Test fun anonymousVisitorPersistsWithoutBecomingAnAccountAndSurvivesSignOut() {
        val generation = MediaSession.snapshot().generation
        MediaSession.rememberVisitor("visitor-one", generation)
        assertFalse(MediaSession.signedIn())
        assertEquals("visitor-one", MediaSession.freshContext().visitor)
        MediaSession.rememberVisitor("replacement", generation)
        assertEquals("visitor-one", MediaSession.snapshot().visitor)
        signIn()
        assertNull(MediaSession.snapshot().visitor)
        MediaSession.signOut()
        MediaSession.initialize(store)
        assertEquals("visitor-one", MediaSession.snapshot().visitor)
    }

    @Test fun webSessionPersistsAndSurvivesAProcessRestart() {
        val before = MediaSession.snapshot().generation
        signIn()
        assertTrue(MediaSession.signedIn())
        assertTrue(MediaSession.snapshot().generation > before)
        assertEquals(cookies, store.read(MediaSession.KEY_WEB_COOKIES))
        assertEquals("0", store.read(MediaSession.KEY_WEB_INDEX))
        assertEquals("owner", store.read(MediaSession.KEY_ACCOUNT_ID))

        MediaSession.initialize(store)
        assertTrue(MediaSession.signedIn())
        assertEquals("owner", MediaSession.snapshot().accountId)
        assertEquals(cookies, MediaSession.snapshot().webSession?.cookies)
        assertEquals(listOf("owner", "brand"), MediaSession.accounts().map { it.id })
        assertEquals("owner", MediaSession.selectedAccount()?.id)
    }

    @Test fun aBrandSelectionRestoresAsTheDelegatedPage() {
        MediaSession.installForTests(web(), accounts().map { it.copy(selected = it.id == "brand") })
        assertEquals("brand-page", MediaSession.snapshot().onBehalfOfUser)
        MediaSession.initialize(store)
        assertEquals("brand", MediaSession.snapshot().accountId)
        assertEquals("brand-page", MediaSession.snapshot().onBehalfOfUser)
    }

    /** MinTube 1.0.17: device-code (OAuth) credentials cannot be used any more; the user signs in again. */
    @Test fun legacyOAuthCredentialsAreWipedOnStart() {
        store.write("auth:refresh_token", "refresh")
        store.write("auth:access_token", "access")
        store.write("auth:client_id", "id")
        store.write(MediaSession.KEY_ACCOUNT_ID, "owner")
        MediaSession.initialize(store)
        assertFalse(MediaSession.signedIn())
        assertNull(store.read("auth:refresh_token"))
        assertNull(store.read("auth:access_token"))
        assertNull(store.read("auth:client_id"))
        assertNull(store.read(MediaSession.KEY_ACCOUNT_ID))
    }

    @Test fun cookiesWithoutAnAccountOrSecretAreDropped() {
        store.write(MediaSession.KEY_WEB_COOKIES, "PREF=only")
        store.write(MediaSession.KEY_ACCOUNT_ID, "owner")
        MediaSession.initialize(store)
        assertFalse(MediaSession.signedIn())
        assertNull(store.read(MediaSession.KEY_WEB_COOKIES))
    }

    @Test fun signOutWipesTheWebSessionAndTheChatSession() {
        signIn()
        store.write(com.hhst.youtubelite.watch.chat.ChatWebSessionStore.KEY, "chat")
        MediaSession.signOut()
        assertFalse(MediaSession.signedIn())
        assertTrue(MediaSession.accounts().isEmpty())
        for (key in listOf(MediaSession.KEY_WEB_COOKIES, MediaSession.KEY_WEB_INDEX, MediaSession.KEY_ACCOUNT_ID,
            MediaSession.KEY_PAGE_ID, MediaSession.KEY_ACCOUNTS, com.hhst.youtubelite.watch.chat.ChatWebSessionStore.KEY))
            assertNull(key, store.read(key))
        MediaSession.initialize(store)
        assertFalse(MediaSession.signedIn())
    }

    @Test fun freshContextIsTheSnapshot() {
        assertFalse(MediaSession.freshContext().signedIn)
        signIn()
        assertEquals(MediaSession.snapshot(), MediaSession.freshContext())
        assertTrue(MediaSession.freshContext().signedIn)
    }

    @Test fun localOperationCannotCrossAnIdentityChange() {
        val generation = MediaSession.snapshot().generation
        var writes = 0
        MediaSession.withAnonymousSession(generation) { writes++ }
        signIn()
        assertThrows(kotlinx.coroutines.CancellationException::class.java) {
            MediaSession.withAnonymousSession(generation) { writes++ }
        }
        assertThrows(kotlinx.coroutines.CancellationException::class.java) {
            MediaSession.withAnonymousSession(MediaSession.snapshot().generation) { writes++ }
        }
        MediaSession.signOut()
        MediaSession.withAnonymousSession(MediaSession.snapshot().generation) { writes++ }
        assertEquals(2, writes)
    }

    @Test fun anonymousVisitorAndCookieRemainPairedAcrossIdentitySwitches() {
        val generation = MediaSession.snapshot().generation
        MediaSession.rememberVisitorIdentity("visitor", "VISITOR_INFO1_LIVE=cookie; SOCS=CAI", generation)
        MediaSession.initialize(store)
        assertEquals("visitor", MediaSession.freshContext().visitor)
        assertTrue(MediaSession.anonymousHomeIdentityVerified(MediaSession.snapshot()))
        signIn()
        assertNull(MediaSession.snapshot().visitorCookie)
        MediaSession.setAnonymousMode(true)
        assertEquals("visitor", MediaSession.snapshot().visitor)
        assertEquals("VISITOR_INFO1_LIVE=cookie; SOCS=CAI", MediaSession.snapshot().visitorCookie)
    }

    @Test fun anonymousModeForcesTheWholeAppOntoTheDeviceIdentityWhileKeepingCredentials() {
        signIn()
        val generation = MediaSession.snapshot().generation
        assertTrue(MediaSession.setAnonymousMode(true))
        assertFalse(MediaSession.signedIn())
        assertNull(MediaSession.snapshot().webSession)
        assertNull(MediaSession.snapshot().accountId)
        assertTrue(MediaSession.snapshot().generation > generation)
        assertFalse(MediaSession.freshContext().signedIn)
        assertEquals(cookies, store.read(MediaSession.KEY_WEB_COOKIES))
        assertEquals("owner", store.read(MediaSession.KEY_ACCOUNT_ID))
    }

    @Test fun anonymousModePersistsAcrossARestartAndSwitchingBackRestoresTheAccount() {
        signIn()
        MediaSession.setAnonymousMode(true)
        MediaSession.initialize(store)
        assertTrue(MediaSession.anonymousMode())
        assertFalse(MediaSession.signedIn())
        assertTrue(MediaSession.setAnonymousMode(false))
        assertTrue(MediaSession.signedIn())
        assertEquals("owner", MediaSession.snapshot().accountId)
    }

    @Test fun signingInAlwaysEndsTheAnonymousSwitch() {
        signIn()
        MediaSession.setAnonymousMode(true)
        signIn()
        assertFalse(MediaSession.anonymousMode())
        assertTrue(MediaSession.signedIn())
        assertNull(store.read(MediaSession.KEY_ANONYMOUS_MODE))
    }

    @Test fun accountFieldsSurviveTheEncodingRoundTrip() {
        signIn(listOf(Account("id 1", "Name With Spaces & +=", "mail@example.com",
            "https://p/x y?z=1&2", selected = true, disabled = false, pageId = "page id")))
        MediaSession.initialize(store)
        val restored = MediaSession.accounts().single()
        assertEquals("Name With Spaces & +=", restored.name)
        assertEquals("https://p/x y?z=1&2", restored.photo)
        assertEquals("page id", restored.pageId)
        assertEquals("id 1", MediaSession.snapshot().accountId)
    }

    @Test fun malformedCachedAccountRowsDoNotPreventStartup() {
        signIn()
        store.write(MediaSession.KEY_ACCOUNTS, store.read(MediaSession.KEY_ACCOUNTS) + "\ninvalid%zz row")
        MediaSession.initialize(store)
        assertTrue(MediaSession.signedIn())
        assertEquals(2, MediaSession.accounts().size)
    }

    @Test fun setAnonymousModeIsIdempotent() {
        assertFalse(MediaSession.setAnonymousMode(false))
        assertTrue(MediaSession.setAnonymousMode(true))
        assertFalse(MediaSession.setAnonymousMode(true))
    }
}
