package com.amber.browser.data

import android.content.Context
import androidx.core.content.edit
import androidx.core.database.sqlite.transaction
import com.amber.browser.browser.siteKey
import com.amber.browser.browser.tabHost
import com.amber.browser.browser.webAddress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.Closeable

data class TunnelSettings(
    val connection: ConnectionProfile,
    val deviceName: String,
    val hostMappings: String = "",
    val networks: String = SettingsRepository.DEFAULT_NETWORK,
    val lazyConnections: Boolean = false,
)

internal data class BrowserProfile(
    val tunnel: TunnelSettings, val startUrl: String?, val sites: List<InternalService>, val auto: Boolean,
)

internal data class ConnectionPreferences(
    val connection: ConnectionProfile, val auto: Boolean, val startUrl: String?,
)

// One repository in the main process. Hot paths read a snapshot, never
// opening SQLite on a terminal frame or a Compose recomposition.
class SettingsRepository(context: Context) : Closeable {
    private val storage = NetworkProfiles(context.applicationContext.filesDir)
    private val helper = AmberDatabase(context.applicationContext, storage.legacyOrigin)
    private val db = helper.writableDatabase
    private val snapshot = MutableStateFlow(readProfile())
    internal val profile = snapshot.asStateFlow()
    private val current get() = snapshot.value

    override fun close() = helper.close()

    init {
        // Never import the deprecated setup key. Preserve legacy UI data
        // for rollback without continuing to mirror settings into it.
        val old = context.getSharedPreferences("amber_settings", Context.MODE_PRIVATE)
        if (old.contains("setup_key") || old.contains("setup_key_iv") || old.contains("background_mode"))
            old.edit { remove("setup_key"); remove("setup_key_iv"); remove("background_mode") }
    }

    private fun readProfile(): BrowserProfile {
        return db.rawQuery("""SELECT profile_key, device_name, start_url, auto_connect
            FROM networks JOIN app_state ON profile_key=active_network WHERE id=1""", null).use {
            check(it.moveToFirst())
            BrowserProfile(TunnelSettings(ConnectionProfile.fromKey(it.getString(0)), it.getString(1)), it.getString(2),
                AmberDatabase.readSites(db, it.getString(0)), it.getInt(3) == 1)
        }
    }

    internal val webProfile get() = storage.profileId(current.tunnel.connection)
    internal fun identityFile(settings: TunnelSettings) = storage.identityFile(settings.connection)
    val autoConnect get() = current.auto
    val startUrl get() = current.startUrl

    internal fun savedProfiles(): List<ConnectionPreferences> = buildList {
        // Prefer the most recently selected NetBird server after using Tailscale.
        db.rawQuery("""SELECT profile_key,auto_connect,start_url FROM networks
            ORDER BY profile_key=(SELECT last_netbird FROM app_state WHERE id=1) DESC,profile_key""", null).use {
            while (it.moveToNext()) add(ConnectionPreferences(ConnectionProfile.fromKey(it.getString(0)),
                it.getInt(1) == 1, it.getString(2)))
        }
    }

    // Serialize each snapshot → transaction → publication, including
    // simultaneous bookmark requests. Reading the current profile stays lock-free.
    @Synchronized
    internal fun configure(
        connection: ConnectionProfile,
        auto: Boolean,
        launch: String? = savedProfiles().firstOrNull { it.connection == connection }?.startUrl,
    ) {
        val start = launch?.let { requireNotNull(webAddress(it)) }
        if (current.tunnel.connection == connection && current.auto == auto && start == startUrl) return
        val network = connection.key
        db.transaction {
            execSQL("INSERT OR IGNORE INTO networks(profile_key,device_name) VALUES(?,?)",
                arrayOf<Any?>(network, "Amber Android"))
            execSQL("UPDATE networks SET start_url=?,auto_connect=? WHERE profile_key=?",
                arrayOf<Any?>(start, if (auto) 1 else 0, network))
            execSQL("UPDATE app_state SET active_network=?,last_netbird=COALESCE(?,last_netbird) WHERE id=1",
                arrayOf<Any?>(network, (connection as? ConnectionProfile.NetBird)?.server))
        }
        snapshot.value = readProfile()
    }

    fun load(): TunnelSettings = current.tunnel
    fun hosts(settings: TunnelSettings): Map<String, String> = settings.hostMappings
        .lineSequence().map(String::trim).filter(String::isNotEmpty)
        .mapNotNull { line ->
            val separator = line.indexOf('=')
            if (separator < 1) return@mapNotNull null
            val host = line.substring(0, separator).trim().lowercase().removeSuffix(".")
            val address = line.substring(separator + 1).trim()
            if (host.isEmpty() || address.isEmpty()) null else host to address
        }.toMap()

    fun networks(settings: TunnelSettings): List<String> = settings.networks
        .split(Regex("[,\\s]+")).map(String::trim).filter(String::isNotEmpty)

    fun services(): List<InternalService> = current.sites

    // Previous versions showed an unbookmarked startup address on Home.
    // Keep that link editable in its own network, without ever navigating to it.
    @Synchronized
    internal fun migrateHomeLink() {
        val url = startUrl?.let(::webAddress) ?: return
        val item = InternalService(url.tabHost(), url)
        val sites = services()
        if (sites.any { it.key == item.key }) persist(sites, null)
        else persist(sites + item, null) { network -> AmberDatabase.insertSite(db, network, item) }
    }

    @Synchronized
    internal fun setStartPage(url: String?) {
        persist(services(), url?.let { requireNotNull(webAddress(it)) })
    }

    @Synchronized
    internal fun saveService(
        service: InternalService,
        previous: InternalService? = null,
        launch: Boolean = previous != null && isStartPage(previous.url),
    ): Boolean {
        val url = requireNotNull(webAddress(service.url))
        val item = InternalService(service.name.trim().ifEmpty { url.tabHost() }, url)
        val before = services()
        // Only an explicit edit may rename a bookmark or clear its startup
        // setting. A replayed add or stale edit must have no side effects.
        if (previous != null && previous !in before) return false
        if (before.bookmarkConflict(item.key, previous) != null) return false
        val edited = if (previous == null) before + item else before.map { if (it == previous) item else it }
        val nextStart = when {
            launch -> url
            previous != null && isStartPage(previous.url) -> null
            else -> startUrl
        }
        persist(edited, nextStart) { network ->
            if (previous == null) AmberDatabase.insertSite(db, network, item)
            else db.execSQL("UPDATE sites SET name=?,url=?,site_key=? WHERE network=? AND site_key=?",
                arrayOf<Any?>(item.name, item.url, item.key, network, previous.key))
        }
        return true
    }

    @Synchronized
    internal fun removeService(item: InternalService) {
        if (item !in services()) return
        persist(services() - item, if (isStartPage(item.url)) null else startUrl) { network ->
            db.execSQL("DELETE FROM sites WHERE network=? AND site_key=?", arrayOf<Any?>(network, item.key))
        }
    }

    private fun isStartPage(url: String) = startUrl?.let(::siteKey) == siteKey(url)

    // Editing a launch bookmark changes its URL and the startup preference
    // atomically. Publish only after commit so a rollback never reaches UI.
    private fun persist(sites: List<InternalService>, start: String?, writeSite: (String) -> Unit = {}) {
        val old = current
        if (old.sites == sites && old.startUrl == start) return
        val network = old.tunnel.connection.key
        db.transaction {
            if (old.sites != sites) writeSite(network)
            if (old.startUrl != start) execSQL("UPDATE networks SET start_url=? WHERE profile_key=?",
                arrayOf<Any?>(start, network))
        }
        snapshot.value = old.copy(sites = sites, startUrl = start)
    }

    companion object {
        const val DEFAULT_NETWORK = "100.64.0.0/10"
    }
}
