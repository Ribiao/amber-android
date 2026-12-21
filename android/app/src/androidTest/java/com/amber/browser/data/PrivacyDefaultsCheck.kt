package com.amber.browser.data

import com.amber.browser.STORAGE_CHECK_PACKAGE
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PrivacyDefaultsCheck {
    @Test fun newProfileWaitsForAnExplicitConnection() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        // This test resets only the dedicated, disposable instrumentation package.
        assumeTrue(app.packageName == STORAGE_CHECK_PACKAGE)
        app.deleteDatabase("amber.db")
        for (prefs in listOf("amber_settings", "hc_hosts")) {
            check(app.getSharedPreferences(prefs, 0).edit().clear().commit())
        }
        SettingsRepository(app).use { repo ->
            val server = DEFAULT_NETBIRD
            assertEquals(server, repo.load().connection.key)
            assertFalse(repo.autoConnect)
            assertNull(repo.startUrl)
            assertTrue(repo.services().isEmpty())
            assertEquals(listOf(server), repo.savedProfiles().map { it.connection.key })
        }
    }
}
