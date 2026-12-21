package com.amber.browser.data

import com.amber.browser.STORAGE_CHECK_PACKAGE
import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class BookmarkCheck {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val first = InternalService("工作台", "http://nas/")
    private val second = InternalService("文件", "http://nas/?files")

    @Before fun prepare() {
        assumeTrue(app.packageName == STORAGE_CHECK_PACKAGE)
        app.deleteDatabase("amber.db")
        for (name in listOf("amber_settings", "hc_hosts")) {
            check(app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit())
        }
    }

    @Test fun homeKeepsLegacyAddressesOncePerNetworkAndPreservesNames() {
        SettingsRepository(app).use { repo ->
            val original = repo.load().connection
            repo.saveService(first)
            repo.configure(original, true, "http://NAS:80")
            repo.migrateHomeLink()
            assertNull(repo.startUrl)
            assertEquals(listOf(first), repo.services())
            assertTrue(repo.autoConnect)
            repo.configure(ConnectionProfile.Tailscale, false, second.url)
            repeat(2) { repo.migrateHomeLink() }
            assertNull(repo.startUrl)
            assertEquals(second.url, repo.services().single().url)
            assertFalse(repo.autoConnect)
            repo.removeService(repo.services().single())
            repo.migrateHomeLink()
            assertTrue(repo.services().isEmpty())
            repo.configure(original, true)
            assertEquals(listOf(first), repo.services())
        }
    }

    @Test fun repeatedAddCannotRenameOrUnsetTheStartPage() {
        SettingsRepository(app).use { repo ->
            repo.saveService(first, launch = true)
            repo.saveService(second)
            val before = repo.profile.value
            repeat(3) { repo.saveService(InternalService("新标题", "HTTP://NAS:80")) }
            assertEquals(listOf(first, second), repo.services())
            assertEquals(first.url, repo.startUrl)
            assertSame(before, repo.profile.value)
        }
        SettingsRepository(app).use {
            assertEquals(listOf(first, second), it.services())
            assertEquals(first.url, it.startUrl)
        }
    }

    @Test fun simultaneousAddsPublishJustOneBookmarkAndOneLaunchAddress() {
        val pool = Executors.newFixedThreadPool(4)
        val start = CountDownLatch(1)
        try {
            SettingsRepository(app).use { repo ->
                val requests = List(16) { i ->
                    pool.submit<Boolean> {
                        start.await()
                        val alias = if (i % 2 == 0) "NAS?files" else "http://nas:80/?files"
                        repo.saveService(InternalService("site-$i", alias), launch = true)
                    }
                }
                start.countDown()
                val winner = requests.indices.single { requests[it].get(5, TimeUnit.SECONDS) }
                val saved = repo.services().single()
                assertEquals("site-$winner", saved.name)
                assertEquals(saved.url, repo.startUrl)
                SettingsRepository(app).use { reopened ->
                    assertEquals(listOf(saved), reopened.services())
                    assertEquals(saved.url, reopened.startUrl)
                }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun editCollisionDoesNotOverwriteOrMoveEitherBookmark() {
        SettingsRepository(app).use { repo ->
            repo.saveService(first, launch = true)
            repo.saveService(second)
            repo.saveService(InternalService("另一个标题", "http://NAS:80/?files"), first)
            assertEquals(listOf(first, second), repo.services())
            assertEquals(first.url, repo.startUrl)
        }
    }

    @Test fun rootQueryAliasesDoNotCreateExtraRows() {
        SettingsRepository(app).use { repo ->
            repo.saveService(second)
            repo.saveService(InternalService("文件", "nas?files"))
            assertEquals(listOf(second), repo.services())
        }
    }

    @Test fun repeatedAndStaleEditsAreNoOpsEvenAtTheDatabaseBoundary() {
        SettingsRepository(app).use { repo ->
            repo.saveService(first, launch = true)
            repo.saveService(second)
            val renamed = first.copy(name = "入口")
            assertTrue(repo.saveService(renamed, first))
            app.openOrCreateDatabase("amber.db", Context.MODE_PRIVATE, null).use { db ->
                for (action in listOf("INSERT", "UPDATE", "DELETE")) {
                    db.execSQL("""CREATE TRIGGER no_$action BEFORE $action ON sites
                        BEGIN SELECT RAISE(ABORT, 'unexpected bookmark write'); END""")
                }
                assertFalse(repo.saveService(second))
                assertFalse(repo.saveService(renamed, first))
                assertFalse(repo.saveService(second, renamed))
                assertTrue(repo.saveService(renamed, renamed))
                assertEquals(listOf(renamed, second), repo.services())
                assertEquals(renamed.url, repo.startUrl)
            }
        }
    }

    @Test fun v2UpgradeDeduplicatesEachNetworkAndPreservesTheFirstNameAndStart() {
        val other = "https://office.example"
        app.openOrCreateDatabase("amber.db", Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("CREATE TABLE networks(management TEXT PRIMARY KEY,device_name TEXT,start_url TEXT)")
            db.execSQL("CREATE TABLE app_state(id INTEGER PRIMARY KEY,active_network TEXT,auto_connect INTEGER)")
            db.execSQL("CREATE TABLE sites(network TEXT,position INTEGER,name TEXT,url TEXT,PRIMARY KEY(network,position))")
            for (server in listOf(DEFAULT_NETBIRD, other)) {
                db.execSQL("INSERT INTO networks VALUES(?, '设备', 'http://NAS:80')", arrayOf(server))
                db.execSQL("INSERT INTO sites VALUES(?,4,'重复','http://NAS:80')", arrayOf(server))
                db.execSQL("INSERT INTO sites VALUES(?,1,'工作台','http://nas/')", arrayOf(server))
                db.execSQL("INSERT INTO sites VALUES(?,2,'文件','http://nas/?files')", arrayOf(server))
                db.execSQL("INSERT INTO sites VALUES(?,7,'重复文件','http://nas?files')", arrayOf(server))
            }
            db.execSQL("INSERT INTO app_state VALUES(1,?,1)", arrayOf(other))
            db.version = 2
        }
        SettingsRepository(app).use { repo ->
            assertTrue(repo.autoConnect)
            assertEquals(other, repo.load().connection.key)
            assertEquals(listOf(first, second), repo.services())
            assertEquals("http://NAS:80", repo.startUrl)
            repo.removeService(first)
            assertNull(repo.startUrl)
            repo.configure(ConnectionProfile.NetBird(DEFAULT_NETBIRD), false)
            assertEquals(listOf(first, second), repo.services())
            assertEquals("http://nas", repo.startUrl)
        }
        app.openOrCreateDatabase("amber.db", Context.MODE_PRIVATE, null).use { db ->
            assertEquals(3, db.version)
            db.rawQuery("SELECT count(*) FROM sites", null).use { it.moveToFirst(); assertEquals(3, it.getInt(0)) }
            assertThrows(SQLiteConstraintException::class.java) {
                db.execSQL("""INSERT INTO sites(network,name,url,site_key)
                    SELECT network,'重复',url,site_key FROM sites LIMIT 1""")
            }
            db.rawQuery("PRAGMA foreign_key_check", null).use { assertEquals(0, it.count) }
        }
    }

    @Test fun sameAddressAndDifferentPreferencesRemainIsolatedAcrossEngines() {
        val office = ConnectionProfile.NetBird("https://office.example")
        val ts = ConnectionProfile.Tailscale
        val tsSite = first.copy(name = "Tailscale 工作台")
        SettingsRepository(app).use { repo ->
            repo.configure(office, true)
            repo.saveService(first, launch = true)
            val nbIdentity = repo.identityFile(repo.load())
            val nbWeb = repo.webProfile
            repo.configure(ts, false)
            assertFalse(repo.autoConnect)
            assertTrue(repo.services().isEmpty())
            assertNull(repo.startUrl)
            assertNotEquals(nbIdentity, repo.identityFile(repo.load()))
            assertNotEquals(nbWeb, repo.webProfile)
            assertNotNull(repo.webProfile)
            repo.saveService(tsSite)
            assertEquals(office, repo.savedProfiles().first().connection)
        }
        SettingsRepository(app).use { repo ->
            assertEquals(ts, repo.load().connection)
            assertFalse(repo.autoConnect)
            assertEquals(listOf(tsSite), repo.services())
            val saved = repo.savedProfiles().first()
            assertTrue(saved.auto)
            assertEquals(first.url, saved.startUrl)
            repo.configure(saved.connection, saved.auto, saved.startUrl)
            assertEquals(first.url, repo.startUrl)
            assertEquals(listOf(first), repo.services())
            assertTrue(repo.autoConnect)
            repo.configure(ts, false)
            assertEquals(listOf(tsSite), repo.services())
            assertNull(repo.startUrl)
        }
    }
}
