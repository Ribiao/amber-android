package com.amber.browser.browser

import com.amber.browser.STORAGE_CHECK_PACKAGE
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.amber.browser.data.ConnectionProfile
import com.amber.browser.data.NetworkProfiles
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WebProfileCheck {
    @Test fun sameIpCanKeepSeparateCookiesAcrossNetworkChanges() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val app = runner.targetContext
        assumeTrue(app.packageName == STORAGE_CHECK_PACKAGE)
        assumeTrue(separateProfiles())
        val storage = NetworkProfiles(app.filesDir)
        val nb = ConnectionProfile.NetBird("https://office.example")
        val ts = ConnectionProfile.Tailscale
        val url = "http://100.64.0.7:1469/"
        runner.runOnMainSync {
            // Exercise the same WebView profile and CookieManager selection
            // used by tabs and downloads. No page or network is opened.
            fun cookie(profile: ConnectionProfile, write: String? = null): String? {
                val view = WebView(app)
                try {
                    view.selectNetworkProfile(storage.profileId(profile))
                    val jar = cookiesFor(view)
                    if (write != null) jar.setCookie(url, "amber_test=$write; Path=/")
                    return jar.getCookie(url)
                } finally {
                    view.destroy()
                }
            }
            assertEquals("amber_test=netbird", cookie(nb, "netbird"))
            assertEquals("amber_test=tailscale", cookie(ts, "tailscale"))
            assertEquals("amber_test=netbird", cookie(nb))
            assertEquals("amber_test=tailscale", cookie(ts))
        }
    }
}
