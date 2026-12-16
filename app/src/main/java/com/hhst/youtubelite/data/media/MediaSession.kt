package com.hhst.youtubelite.data.media

import com.liskovsoft.youtubeapi.videoinfo.V2.Account
import com.liskovsoft.youtubeapi.videoinfo.V2.AccountSession
import com.liskovsoft.youtubeapi.videoinfo.V2.HttpClient
import com.liskovsoft.youtubeapi.videoinfo.V2.RequestContext
import com.liskovsoft.youtubeapi.videoinfo.V2.WebSession
import java.net.URLDecoder
import java.net.URLEncoder

/** Persistent auth fields backing [MediaSession]. Encrypted prefs in production, memory in tests. */
interface AuthStore {
    fun read(key: String): String?
    fun write(key: String, value: String?)
}

/**
 * Credential storage over SharedPreferences with every value sealed by
 * [com.hhst.youtubelite.core.CredentialCipher] (AndroidKeyStore AES-GCM).
 */
class PreferencesAuthStore(context: android.content.Context) : AuthStore {
    private val prefs = context.getSharedPreferences("media-auth", android.content.Context.MODE_PRIVATE)

    override fun read(key: String): String? =
        prefs.getString(key, null)?.let(com.hhst.youtubelite.core.CredentialCipher::decrypt)

    override fun write(key: String, value: String?) {
        if (value == null) {
            check(prefs.edit().remove(key).commit()) { "auth_write_failed" }
            return
        }
        // Identical values (e.g. an unchanged access token across refreshes)
        // must not rewrite the same credential on every request.
        if (read(key) == value) return
        check(prefs.edit().putString(key, com.hhst.youtubelite.core.CredentialCipher.encrypt(value)).commit()) {
            "auth_write_failed"
        }
    }
}

class MemoryAuthStore : AuthStore {
    val values = mutableMapOf<String, String>()
    override fun read(key: String): String? = values[key]
    override fun write(key: String, value: String?) {
        if (value == null) values.remove(key) else values[key] = value
    }
}

/** Credential-free session state observed by UI and owner-scoped local stores. */
data class MediaSessionIdentity(val generation: Long, val signedIn: Boolean)

/**
 * The signed-in identity is a YouTube web session (cookies + SESSION_INDEX), captured by
 * [com.hhst.youtubelite.account.SignInActivity] and validated by [AccountSession.install]; MSC v1.0.1
 * has no device-code/OAuth sign-in. [AccountSession] carries the account list and bumps the
 * generation on every identity change so in-flight reads from the previous identity are discarded.
 * Cookies live only in the encrypted [AuthStore] and are never logged.
 */
object MediaSession {
    internal const val KEY_WEB_COOKIES = "auth:web_cookies"
    internal const val KEY_WEB_INDEX = "auth:web_index"
    internal const val KEY_ACCOUNT_ID = "auth:account_id"
    internal const val KEY_PAGE_ID = "auth:page_id"
    internal const val KEY_ACCOUNTS = "auth:accounts"
    /** Device-code (OAuth) credentials from MinTube 1.0.16 and older; wiped on start. */
    private val LEGACY_KEYS = listOf("auth:client_id", "auth:client_secret", "auth:device_id",
        "auth:refresh_token", "auth:access_token", "auth:access_expires")
    internal const val KEY_VISITOR = "visitor:identity"
    internal const val KEY_VISITOR_COOKIE = "visitor:cookie"
    internal const val KEY_VISITOR_PAIR = "visitor:pair"
    /** Persisted "On this device" switch: the whole app runs anonymous; credentials stay. */
    internal const val KEY_ANONYMOUS_MODE = "auth:anonymous_mode"

    private val lock = Any()
    private var store: AuthStore? = null
    private var session = AccountSession()
    private var visitor: String? = null
    private var visitorCookie: String? = null
    private var visitorPairVerified = false
    private var anonymousMode = false
    /** Extra generation offset from anonymous-mode flips; the derived generation never collides. */
    private var identityEpoch = 0L
    private var privateMode: () -> Boolean = { false }
    /** Null keeps the library defaults (tests and pre-start code paths). */
    private var contentLocale: ContentLocale? = null
    private val _changes = kotlinx.coroutines.flow.MutableStateFlow(MediaSessionIdentity(0L, false))
    val changes: kotlinx.coroutines.flow.StateFlow<MediaSessionIdentity> = _changes

    private fun changed() {
        val current = snapshot()
        _changes.value = MediaSessionIdentity(current.generation, current.signedIn)
    }

    /** Rebuilds the session from the store; safe to call again (tests reset state this way). */
    fun initialize(store: AuthStore, privateMode: () -> Boolean = { false }) {
        synchronized(lock) {
            this.store = store
            this.privateMode = privateMode
            contentLocale = null
            visitor = store.read(KEY_VISITOR)?.takeIf { it.isNotBlank() }
            visitorCookie = store.read(KEY_VISITOR_COOKIE)?.takeIf { it.isNotBlank() }
            visitorPairVerified = visitor?.let { id -> visitorCookie?.let { cookie ->
                store.read(KEY_VISITOR_PAIR) == visitorPairDigest(id, cookie)
            } } == true
            if (visitorCookie != null && !visitorPairVerified) {
                visitor = null
                store.write(KEY_VISITOR, null)
            }
            anonymousMode = store.read(KEY_ANONYMOUS_MODE) == "1"
            session = AccountSession()
            // An OAuth sign-in from an older version cannot be carried over: sign in again.
            if (LEGACY_KEYS.any { !store.read(it).isNullOrBlank() }) {
                LEGACY_KEYS.forEach { store.write(it, null) }
                wipeLocked()
            }
            val cookies = store.read(KEY_WEB_COOKIES)?.takeIf { it.isNotBlank() }
            val accountId = store.read(KEY_ACCOUNT_ID)?.takeIf { it.isNotBlank() }
            val web = cookies?.let { runCatching { WebSession(it, store.read(KEY_WEB_INDEX)?.toIntOrNull() ?: 0) }.getOrNull() }
            if (web == null || !web.signedIn || accountId == null) {
                if (cookies != null) wipeLocked()
                changed()
                return
            }
            // Optimistic restore: requests are signed at once; [refreshAccounts] revalidates and
            // brings the account list back in the background.
            session.installOptimistic(web, accountId, store.read(KEY_PAGE_ID)?.takeIf { it.isNotBlank() })
            restoredAccounts = decodeAccounts(store.read(KEY_ACCOUNTS).orEmpty(), accountId)
            changed()
        }
    }

    /** Accounts persisted with the session, shown until [refreshAccounts] reloads them. */
    @Volatile private var restoredAccounts: List<Account> = emptyList()

    /** Main-thread safe: the cached context, possibly holding a stale access token.
     *  The persisted anonymous mode forces the whole app (Home, Watch, library) onto
     *  the device identity while the signed-in account stays selectable.
     *  It carries the content language but never the region override: player, watch/next,
     *  Shorts and download resolution keep MSC's default `gl`. Region-scoped discovery
     *  reads opt in through [withContentRegion]. */
    /** A signed-in web session is kept, even while anonymous mode hides it from requests. */
    fun hasStoredSession(): Boolean = synchronized(lock) { session.snapshot().signedIn }

    fun snapshot(): RequestContext = synchronized(lock) { session.snapshot().let {
        val base = when {
            anonymousMode -> it.anonymous().copy(visitor = visitor, visitorCookie = visitorCookie)
            it.signedIn -> it
            else -> it.copy(visitor = visitor, visitorCookie = visitorCookie)
        }
        val locale = contentLocale
        if (locale == null) base.copy(generation = base.generation + identityEpoch)
        else base.copy(language = locale.language, generation = base.generation + identityEpoch)
    } }

    /**
     * Adds the region override (`gl`) for Home/discovery, trending, Explore, search and
     * suggestions only. A player request sent with a `gl` that disagrees with the network's
     * country (for example `gl=VN` over a foreign VPN) returned media URLs that googlevideo
     * rejected with 403 for geo-restricted videos, so playback requests must not use this.
     */
    fun withContentRegion(context: RequestContext): RequestContext =
        contentLocale()?.let { context.copy(region = it.region) } ?: context

    fun contentLocale(): ContentLocale? = synchronized(lock) { contentLocale }

    /**
     * Sets the content `hl` every request carries and the `gl` that [withContentRegion] adds. A change after the first value bumps the
     * generation like [setAnonymousMode]: in-flight reads of the previous locale abort with
     * "session_changed", pagination cursors stop matching and screens reload, so rows in two
     * languages or regions never mix. Returns true when the locale changed.
     */
    fun setContentLocale(locale: ContentLocale): Boolean = synchronized(lock) {
        val previous = contentLocale
        if (previous == locale) return false
        contentLocale = locale
        if (previous == null) return false
        identityEpoch += 1
        changed()
        true
    }
    fun privateBrowsing(): Boolean = privateMode()

    fun anonymousMode(): Boolean = synchronized(lock) { anonymousMode }

    /**
     * Switches the whole app between the device identity and the signed-in account.
     * Bumps the generation, so in-flight account reads abort with "session_changed"
     * and caches keyed by identity stop matching. Returns true when the mode changed.
     */
    fun setAnonymousMode(enabled: Boolean): Boolean = synchronized(lock) {
        if (anonymousMode == enabled) return false
        anonymousMode = enabled
        identityEpoch += 1
        store?.write(KEY_ANONYMOUS_MODE, if (enabled) "1" else null)
        changed()
        true
    }

    internal fun <T> withAnonymousSession(generation: Long, block: () -> T): T = synchronized(lock) {
        val current = snapshot()
        if (current.signedIn || current.generation != generation) throw kotlinx.coroutines.CancellationException("Session changed")
        block()
    }

    /** Device-store access for the explicit device library source: guarded against identity
     * changes only, so a signed-in user may still read and write on-device collections. */
    internal fun <T> withUnchangedSession(generation: Long, block: () -> T): T = synchronized(lock) {
        if (snapshot().generation != generation) throw kotlinx.coroutines.CancellationException("Session changed")
        block()
    }

    fun rememberVisitor(value: String?, generation: Long) = synchronized(lock) {
        if (value.isNullOrBlank() || value.length > 4096 || snapshot().generation != generation ||
            snapshot().signedIn || visitor != null || visitorCookie != null && !visitorPairVerified) return@synchronized
        visitor = value
        store?.write(KEY_VISITOR, value)
    }

    internal fun rememberVisitorIdentity(value: String?, cookie: String, generation: Long) = synchronized(lock) {
        val current = snapshot()
        if (current.signedIn || current.generation != generation || value.isNullOrBlank() || value.length > 4096 ||
            cookie.length > 4096 || cookie.any { it == '\r' || it == '\n' } || visitorPairVerified) return@synchronized
        store?.write(KEY_VISITOR, value)
        store?.write(KEY_VISITOR_COOKIE, cookie)
        store?.write(KEY_VISITOR_PAIR, visitorPairDigest(value, cookie))
        visitor = value
        visitorCookie = cookie
        visitorPairVerified = true
    }
    internal fun anonymousHomeIdentityVerified(context: RequestContext): Boolean = synchronized(lock) {
        visitorPairVerified && !context.signedIn && context.visitor == visitor && context.visitorCookie == visitorCookie
    }
    private fun visitorPairDigest(visitor: String, cookie: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest("$visitor\u0000$cookie".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    fun signedIn(): Boolean = snapshot().signedIn
    fun accounts(): List<Account> = session.accounts().ifEmpty { if (snapshot().signedIn) restoredAccounts else emptyList() }
    fun selectedAccount(): Account? {
        val current = snapshot().accountId
        return accounts().firstOrNull { it.id == current } ?: accounts().firstOrNull { it.selected }
    }

    /**
     * Worker threads only ([MediaClient] resolves its context inside its pool). Web sessions sign
     * each request themselves, so there is no token to refresh: this is [snapshot].
     */
    fun freshContext(): RequestContext = snapshot()

    /**
     * Validates a web sign-in (network: account list and active identity) and makes it the app's
     * identity. Worker thread only. Ends the "On this device" switch.
     */
    fun completeWebSignIn(web: WebSession, http: HttpClient): RequestContext {
        val target = synchronized(lock) { session }
        val installed = target.install(web, http).requireValue()
        synchronized(lock) {
            if (session !== target) throw kotlinx.coroutines.CancellationException("Session changed")
            if (anonymousMode) {
                anonymousMode = false
                identityEpoch += 1
                store?.write(KEY_ANONYMOUS_MODE, null)
            }
            restoredAccounts = emptyList()
            persistLocked(installed)
            changed()
        }
        return installed
    }

    /** Tests: a signed-in web session and its accounts, installed without the network. */
    internal fun installForTests(web: WebSession, accounts: List<Account>) {
        synchronized(lock) {
            val selected = accounts.firstOrNull { it.selected } ?: accounts.first()
            session.installOptimistic(web, selected.id, selected.pageId)
            restoredAccounts = accounts.map { it.copy(selected = it.id == selected.id) }
            if (anonymousMode) { anonymousMode = false; identityEpoch += 1; store?.write(KEY_ANONYMOUS_MODE, null) }
            store?.write(KEY_ACCOUNTS, encodeAccounts(restoredAccounts))
            persistLocked(session.snapshot())
            changed()
        }
    }

    /** Revalidates the restored web session and reloads its accounts. Worker thread only. */
    fun refreshAccounts(http: HttpClient) {
        val (target, web) = synchronized(lock) { session to session.snapshot().webSession }
        if (web == null || !web.signedIn) return
        val result = target.update(web, http)
        synchronized(lock) {
            if (session !== target) return
            val failure = result.error
            if (failure != null) {
                // Cookies YouTube no longer accepts sign the user out; a network failure keeps them.
                if (failure.kind == com.liskovsoft.youtubeapi.videoinfo.V2.RequestFailure.AUTH) {
                    session.clear(); restoredAccounts = emptyList(); wipeLocked(); changed()
                }
                return
            }
            restoredAccounts = emptyList()
            persistLocked(session.snapshot())
            changed()
        }
    }

    private fun persistLocked(context: RequestContext) {
        val s = store ?: return
        val web = context.webSession ?: return
        s.write(KEY_WEB_COOKIES, web.cookies)
        s.write(KEY_WEB_INDEX, web.accountIndex.toString())
        s.write(KEY_ACCOUNT_ID, context.accountId)
        s.write(KEY_PAGE_ID, context.onBehalfOfUser)
        s.write(KEY_ACCOUNTS, encodeAccounts(session.accounts().ifEmpty { restoredAccounts }))
    }

    fun updateAccounts(accounts: List<Account>, expectedGeneration: Long): Boolean = synchronized(lock) {
        if (snapshot().generation != expectedGeneration || !session.updateAccounts(accounts)) return false
        store?.write(KEY_ACCOUNT_ID, session.snapshot().accountId)
        store?.write(KEY_ACCOUNTS, encodeAccounts(session.accounts()))
        changed()
        true
    }

    fun selectAccount(id: String): Boolean = synchronized(lock) {
        if (!session.select(id)) return false
        if (anonymousMode) {
            anonymousMode = false
            identityEpoch += 1
            store?.write(KEY_ANONYMOUS_MODE, null)
        }
        store?.write(KEY_ACCOUNT_ID, session.snapshot().accountId)
        store?.write(KEY_PAGE_ID, session.snapshot().onBehalfOfUser)
        store?.write(KEY_ACCOUNTS, encodeAccounts(session.accounts()))
        changed()
        true
    }

    fun signOut() {
        synchronized(lock) {
            session.clear()
            restoredAccounts = emptyList()
            wipeLocked()
            changed()
        }
    }

    /** Drops account state. */
    private fun wipeLocked() {
        val s = store ?: return
        listOf(KEY_WEB_COOKIES, KEY_WEB_INDEX, KEY_ACCOUNT_ID, KEY_PAGE_ID, KEY_ACCOUNTS,
            com.hhst.youtubelite.watch.chat.ChatWebSessionStore.KEY)
            .forEach { s.write(it, null) }
    }

    // URL-encoded fields never contain the space/newline separators, so the format stays parseable.
    private fun encodeAccounts(accounts: List<Account>): String = accounts.joinToString("\n") { account ->
        listOf(account.id, account.name.orEmpty(), account.email.orEmpty(), account.photo.orEmpty(),
            account.pageId.orEmpty(), account.disabled.toString()).joinToString(" ") { URLEncoder.encode(it, Charsets.UTF_8) }
    }

    private fun decodeAccounts(body: String, selectedId: String?): List<Account> = body.lines().mapNotNull { line ->
        if (line.isBlank()) return@mapNotNull null
        val fields = runCatching { line.split(" ").map { URLDecoder.decode(it, Charsets.UTF_8) } }
            .getOrNull() ?: return@mapNotNull null
        if (fields.size !in 5..6 || fields[0].isBlank()) return@mapNotNull null
        Account(fields[0], fields[1].ifBlank { null }, fields[2].ifBlank { null }, fields[3].ifBlank { null },
            fields[0] == selectedId, fields.getOrNull(5) == "true", fields[4].ifBlank { null })
    }
}
