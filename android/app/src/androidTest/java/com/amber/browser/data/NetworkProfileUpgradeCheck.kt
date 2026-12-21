package com.amber.browser.data

import com.amber.browser.STORAGE_CHECK_PACKAGE
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class NetworkProfileUpgradeCheck {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val root get() = File(app.filesDir, "netbird")
    private val oldFile get() = File(root, "config.json")
    private val original = "https://office.example"
    private val other = "https://lab.example:9443"
    private val legacy = """{"PrivateKey":"synthetic-test-only","ManagementURL":{
        "Scheme":"https","Opaque":"","User":null,"Host":"OFFICE.EXAMPLE:443",
        "Path":"","RawPath":"","ForceQuery":false,"RawQuery":"","Fragment":"","RawFragment":""
    },"Nested":{"ManagementURL":"https://ignored.invalid"}}"""

    @Before fun prepare() {
        assumeTrue(app.packageName == STORAGE_CHECK_PACKAGE)
        clean()
        check(root.mkdirs())
        oldFile.writeText(legacy)
    }

    @After fun clean() {
        if (app.packageName != STORAGE_CHECK_PACKAGE) return
        check(root.deleteRecursively())
        app.deleteDatabase("amber.db")
        for (name in listOf("amber_settings", "hc_hosts")) {
            check(app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit())
        }
    }

    @Test fun v2KeepsIdentityAndWebViewBoundToTheirOriginalServer() {
        // Reproduce the installed v2 schema without running the new initialization logic.
        app.openOrCreateDatabase("amber.db", Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("CREATE TABLE networks(management TEXT PRIMARY KEY,device_name TEXT,start_url TEXT)")
            db.execSQL("CREATE TABLE app_state(id INTEGER PRIMARY KEY,active_network TEXT,auto_connect INTEGER)")
            db.execSQL("CREATE TABLE sites(network TEXT,position INTEGER,name TEXT,url TEXT,PRIMARY KEY(network,position))")
            db.execSQL("INSERT INTO networks VALUES(?, '旧设备', 'http://host.lan/work')", arrayOf(original))
            db.execSQL("INSERT INTO networks VALUES(?, '备用', NULL)", arrayOf(other))
            db.execSQL("INSERT INTO sites VALUES(?,0,'工作区','http://host.lan/work')", arrayOf(original))
            db.execSQL("INSERT INTO app_state VALUES(1,?,1)", arrayOf(other))
            db.version = 2
        }
        val profiles = NetworkProfiles(app.filesDir)
        val priorCustom = profiles.identityFile(ConnectionProfile.NetBird(other))
        priorCustom.parentFile!!.mkdirs()
        priorCustom.writeText("custom-test-profile")
        SettingsRepository(app).use { repo ->
            assertTrue(repo.autoConnect)
            assertEquals(other, repo.load().connection.key)
            assertEquals(priorCustom, repo.identityFile(repo.load()))
            assertEquals(priorCustom.parentFile!!.name, repo.webProfile)
            repo.configure(ConnectionProfile.NetBird(original), true)
            assertEquals(oldFile, repo.identityFile(repo.load()))
            assertNull(repo.webProfile)
            assertEquals("旧设备", repo.load().deviceName)
            assertEquals("http://host.lan/work", repo.startUrl)
            assertEquals("工作区", repo.services().single().name)
            repo.configure(ConnectionProfile.NetBird(DEFAULT_NETBIRD), false)
            assertNotEquals(oldFile, repo.identityFile(repo.load()))
            assertNotEquals(priorCustom, repo.identityFile(repo.load()))
            assertNotNull(repo.webProfile)
            assertNull(repo.startUrl)
            assertTrue(repo.services().isEmpty())
            repo.configure(ConnectionProfile.NetBird(original), true)
        }
        SettingsRepository(app).use {
            assertTrue(it.autoConnect)
            assertEquals(oldFile, it.identityFile(it.load()))
            assertNull(it.webProfile)
        }
        assertEquals(legacy, oldFile.readText())
        assertEquals("custom-test-profile", priorCustom.readText())
    }

    @Test fun preDatabasePlaceholderDoesNotRedirectAnExistingLogin() {
        val pref = app.getSharedPreferences("amber_settings", Context.MODE_PRIVATE)
        check(pref.edit().putString("management_url", DEFAULT_NETBIRD).putBoolean("auto_connect", true).commit())
        SettingsRepository(app).use {
            assertEquals(original, it.load().connection.key)
            assertEquals(oldFile, it.identityFile(it.load()))
            assertTrue(it.autoConnect)
        }
    }

    @Test fun existingScopedIdentityWinsOverConflictingUnscopedState() {
        oldFile.delete()
        val hashed = NetworkProfiles(app.filesDir).identityFile(ConnectionProfile.NetBird(original))
        hashed.parentFile!!.mkdirs()
        hashed.writeText("existing-identity")
        oldFile.writeText(legacy)
        val fresh = NetworkProfiles(app.filesDir)
        assertEquals(hashed, fresh.identityFile(ConnectionProfile.NetBird(original)))
        assertNotNull(fresh.profileId(ConnectionProfile.NetBird(original)))
        assertEquals(legacy, oldFile.readText())
    }

    @Test fun malformedOrAmbiguousStateCanNeverSelectTheRootIdentity() {
        for (bad in listOf("", "{", """{"ManagementURL":null}""",
            """{"ManagementURL":"https://office.example","ManagementURL":"https://lab.example"}""",
            """{"ManagementURL":{"Host":"office.example","Scheme":"https","Path":"/secrets"}}""",
            """{"ManagementURL":"https://office.example?token=test"}""",
            """{"ManagementURL":"https://office.example""""
        )) {
            oldFile.writeText(bad)
            val profiles = NetworkProfiles(app.filesDir)
            assertNull(profiles.legacyOrigin)
            assertNotEquals(oldFile, profiles.identityFile(ConnectionProfile.NetBird(original)))
            assertNotEquals(oldFile, profiles.identityFile(ConnectionProfile.NetBird(DEFAULT_NETBIRD)))
            assertEquals(bad, oldFile.readText())
        }
        oldFile.writeText("""{"ManagementURL":"https://Lab.Example:9443/"}""")
        val stringForm = NetworkProfiles(app.filesDir)
        assertEquals(oldFile, stringForm.identityFile(ConnectionProfile.NetBird(other)))
        assertNotEquals(oldFile, stringForm.identityFile(ConnectionProfile.NetBird("https://lab.example")))
        assertNotEquals(oldFile, stringForm.identityFile(ConnectionProfile.NetBird("http://lab.example:9443")))
        assertNotEquals(oldFile, stringForm.identityFile(ConnectionProfile.Tailscale))
    }
}
