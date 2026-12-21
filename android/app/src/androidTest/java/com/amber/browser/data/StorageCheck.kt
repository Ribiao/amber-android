package com.amber.browser.data

import com.amber.browser.STORAGE_CHECK_PACKAGE
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.amber.browser.tunnel.TunnelController
import com.amber.browser.tunnel.TunnelStatus
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// Run with -PstorageCheck=true. Never seed or clear a real Amber profile.
@RunWith(AndroidJUnit4::class)
class StorageCheck {
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val app get() = runner.targetContext
    private val dbPath get() = app.getDatabasePath("amber.db")
    private fun prefs(name: String) = app.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val pc = "http://100.64.0.7:1469/"
    private val other = "https://lab.example:8443"
    private val sample = InternalService("站点", "http://intranet.example/")

    @Before fun prepare() {
        assumeTrue(app.packageName == STORAGE_CHECK_PACKAGE)
        app.deleteDatabase("amber.db")
        for (name in listOf("amber_settings", "hc_hosts")) check(prefs(name).edit().clear().commit())
    }

    @Test fun importOnceWithoutCopyingCredentials() {
        val identity = NetworkProfiles(app.filesDir).identityFile(ConnectionProfile.NetBird(DEFAULT_NETBIRD))
        identity.parentFile!!.mkdirs()
        identity.writeText("test-identity-not-a-real-key")
        val legacy = prefs("amber_settings")
        check(legacy.edit().putString("management_url", "https://api.netbird.io")
            .putString("device_name", "测试设备").putBoolean("auto_connect", false)
            .putString("internal_services", """[{"name":"站点","url":"http://intranet.example/"},{}]""")
            .putString("setup_key", "test-key-not-for-storage").commit())
        check(prefs("hc_hosts").edit().putBoolean("useAgent", true).putString("ip", "100.64.0.7")
            .putInt("agentPort", 7822).putString("amber.agent.identity.v1", "test-wrapped-data").commit())
        SettingsRepository(app).use {
            assertEquals(DEFAULT_NETBIRD, it.load().connection.key)
            assertEquals("测试设备", it.load().deviceName)
            assertEquals(pc, it.startUrl)
            assertFalse(it.autoConnect)
            assertEquals(listOf(sample, InternalService("Amber Web", pc)), it.services())
            assertFalse(legacy.contains("setup_key"))
            it.configure(ConnectionProfile.NetBird(DEFAULT_NETBIRD), true)
        }
        check(legacy.edit().putString("device_name", "stale").putString("internal_services", "[]").commit())
        SettingsRepository(app).use {
            assertEquals("测试设备", it.load().deviceName)
            assertEquals(pc, it.startUrl)
            assertTrue(it.autoConnect)
            assertEquals(listOf(sample, InternalService("Amber Web", pc)), it.services())
        }
        assertEquals("test-identity-not-a-real-key", identity.readText())
        assertEquals("test-wrapped-data", prefs("hc_hosts").getString("amber.agent.identity.v1", null))
        val raw = dbPath.readBytes().toString(Charsets.ISO_8859_1)
        for (sentinel in listOf("test-wrapped-data", "test-key-not-for-storage", "test-identity-not-a-real-key"))
            assertFalse(sentinel in raw)
    }

    @Test fun sameIpUsesSeparateSitesAndStartupAddressesAfterRestart() {
        val second = "http://100.64.0.7:20469/"
        SettingsRepository(app).use {
            it.setStartPage(pc)
            it.saveService(sample)
            it.configure(ConnectionProfile.NetBird(other), false)
            assertNull(it.startUrl)
            assertTrue(it.services().isEmpty())
            it.saveService(InternalService("实验室", second), launch = true)
        }
        SettingsRepository(app).use {
            assertEquals(other, it.load().connection.key)
            assertFalse(it.autoConnect)
            assertEquals(second, it.startUrl)
            it.configure(ConnectionProfile.NetBird(DEFAULT_NETBIRD), true)
            assertEquals(listOf(sample), it.services())
            assertEquals(pc, it.startUrl)
            it.configure(ConnectionProfile.NetBird(other), true)
            assertEquals(second, it.services().single().url)
        }
    }

    @Test fun editsAndDeletesAreAtomicWithTheStartupPreference() {
        SettingsRepository(app).use { repo ->
            repo.saveService(sample, launch = true)
            val edited = InternalService("改名", "http://nas.local:5000/Files")
            repo.saveService(edited, sample)
            assertEquals(edited.url, repo.startUrl)
            assertEquals(listOf(edited), repo.services())
            assertThrows(IllegalArgumentException::class.java) { repo.setStartPage("file:///tmp/private") }
            assertEquals(edited.url, repo.startUrl)
            SQLiteDatabase.openDatabase(dbPath.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.execSQL("""CREATE TRIGGER fail_edit BEFORE UPDATE ON networks
                    BEGIN SELECT RAISE(ABORT, 'simulated failure'); END""")
                assertThrows(SQLiteException::class.java) { repo.removeService(edited) }
                assertEquals(listOf(edited), repo.services())
                db.execSQL("DROP TRIGGER fail_edit")
            }
        }
        SettingsRepository(app).use {
            assertEquals(it.services().single().url, it.startUrl)
            it.removeService(it.services().single())
            assertNull(it.startUrl)
            assertTrue(it.services().isEmpty())
        }
    }

    private fun seedOldDatabase(active: String = other) {
        app.openOrCreateDatabase("amber.db", Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("CREATE TABLE networks(management TEXT PRIMARY KEY NOT NULL,device_name TEXT,web_port INTEGER,selected_ip TEXT)")
            db.execSQL("CREATE TABLE app_state(id INTEGER PRIMARY KEY,active_network TEXT REFERENCES networks(management),auto_connect INTEGER)")
            db.execSQL("CREATE TABLE sites(network TEXT REFERENCES networks(management),position INTEGER,name TEXT,url TEXT,PRIMARY KEY(network, position))")
            db.execSQL("CREATE TABLE computers(network TEXT REFERENCES networks(management),ip TEXT,port INTEGER,PRIMARY KEY(network,ip))")
            db.execSQL("INSERT INTO networks VALUES(?, '手机',1469,'100.64.0.7')", arrayOf(DEFAULT_NETBIRD))
            db.execSQL("INSERT INTO networks VALUES(?, '备用',1668,'100.64.0.7')", arrayOf(other))
            db.execSQL("INSERT INTO sites VALUES(?,0,'Amber','http://100.64.0.7:1469')", arrayOf(DEFAULT_NETBIRD))
            db.execSQL("INSERT INTO sites VALUES(?,1,'资料','http://nas.local/folder')", arrayOf(DEFAULT_NETBIRD))
            db.execSQL("INSERT INTO computers VALUES(?, '100.64.0.7',NULL)", arrayOf(DEFAULT_NETBIRD))
            db.execSQL("INSERT INTO computers VALUES(?, '100.64.0.8',28080)", arrayOf(DEFAULT_NETBIRD))
            db.execSQL("INSERT INTO computers VALUES(?, '100.64.0.7',20001)", arrayOf(other))
            db.execSQL("INSERT INTO computers VALUES(?, '100.64.0.8',NULL)", arrayOf(other))
            db.execSQL("INSERT INTO app_state VALUES(1,?,0)", arrayOf(active))
            db.version = 1
        }
    }

    @Test fun migratesV1WithAllNetworkSpecificOverridesAndKeepsBookmarkOrder() {
        seedOldDatabase()
        SettingsRepository(app).use {
            assertFalse(it.autoConnect)
            assertEquals("备用", it.load().deviceName)
            assertEquals("http://100.64.0.7:20001/", it.startUrl)
            assertEquals(listOf(it.startUrl, "http://100.64.0.8:1668/"), it.services().map { site -> site.url })
            it.configure(ConnectionProfile.NetBird(DEFAULT_NETBIRD), false)
            assertEquals(pc, it.startUrl)
            assertEquals(listOf("Amber", "资料", "Amber Web · 100.64.0.8"), it.services().map { site -> site.name })
            assertEquals("http://100.64.0.8:28080/", it.services().last().url)
        }
        SettingsRepository(app).use {
            assertEquals(pc, it.startUrl)
            assertEquals(3, it.services().size)
        }
        app.openOrCreateDatabase("amber.db", Context.MODE_PRIVATE, null).use {
            assertEquals(3, it.version)
            it.rawQuery("PRAGMA foreign_key_check", null).use { rows -> assertEquals(0, rows.count) }
        }
    }

    @Test fun failedMigrationLeavesV1AndItsComputersIntact() {
        seedOldDatabase("orphan")
        AmberDatabase(app).use { helper ->
            assertThrows(SQLiteException::class.java) { helper.writableDatabase }
        }
        app.openOrCreateDatabase("amber.db", Context.MODE_PRIVATE, null).use { db ->
            assertEquals(1, db.version)
            db.rawQuery("SELECT ip FROM computers", null).use { rows -> assertEquals(4, rows.count) }
            db.execSQL("UPDATE app_state SET active_network=?", arrayOf(other))
        }
        SettingsRepository(app).use { assertEquals("http://100.64.0.7:20001/", it.startUrl) }
    }

    @Test fun failedSwitchRollsBackTheEntireProfile() {
        SettingsRepository(app).use { repo ->
            SQLiteDatabase.openDatabase(dbPath.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.execSQL("""CREATE TRIGGER fail_switch BEFORE UPDATE ON app_state
                    BEGIN SELECT RAISE(ABORT, 'simulated failure'); END""")
                assertThrows(SQLiteException::class.java) { repo.configure(ConnectionProfile.NetBird(other), false) }
                assertEquals(listOf(DEFAULT_NETBIRD), repo.savedProfiles().map { it.connection.key })
                assertEquals(DEFAULT_NETBIRD, repo.load().connection.key)
                assertTrue(db.isDatabaseIntegrityOk)
            }
        }
        SettingsRepository(app).use { assertEquals(DEFAULT_NETBIRD, it.load().connection.key) }
    }

    @Test fun switchingWhileWaitingOnlyFollowsTheSelectedNetwork() {
        SettingsRepository(app).use { repo ->
            runner.runOnMainSync {
                val controller = TunnelController(app, repo)
                try {
                    controller.start()
                    assertEquals(TunnelStatus.WAITING_NETWORK, controller.state.value.status)
                    repo.configure(ConnectionProfile.Tailscale, false)
                    controller.switchProfile()
                    assertEquals(TunnelStatus.STOPPED, controller.state.value.status)
                    repo.configure(ConnectionProfile.NetBird(other), true)
                    controller.switchProfile()
                    assertEquals(TunnelStatus.WAITING_NETWORK, controller.state.value.status)
                    repo.configure(ConnectionProfile.Tailscale, false)
                    controller.switchProfile()
                    assertEquals(TunnelStatus.STOPPED, controller.state.value.status)
                    assertNull(controller.state.value.accessNodes.firstOrNull())
                } finally {
                    controller.dispose()
                }
            }
        }
    }

    @Test fun manualConnectAndDisconnectNeverChangeStartupPreference() {
        for (auto in listOf(false, true)) {
            SettingsRepository(app).use { repo ->
                repo.configure(ConnectionProfile.NetBird(DEFAULT_NETBIRD), auto)
                runner.runOnMainSync {
                    val controller = TunnelController(app, repo)
                    try {
                        // No Activity attached, so the test cannot start an SDK login.
                        controller.start()
                        assertEquals(TunnelStatus.WAITING_NETWORK, controller.state.value.status)
                        assertEquals(auto, repo.autoConnect)
                        controller.disconnect()
                        assertEquals(auto, repo.autoConnect)
                    } finally {
                        controller.dispose()
                    }
                }
            }
            SettingsRepository(app).use { assertEquals(auto, it.autoConnect) }
        }
    }
}
