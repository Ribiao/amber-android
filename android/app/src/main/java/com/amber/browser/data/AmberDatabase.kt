package com.amber.browser.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray

// SQLiteOpenHelper runs onCreate inside the version transaction. Rollback
// leaves the source preferences intact and the next launch can retry.
internal class AmberDatabase(
    private val app: Context,
    private val legacyOrigin: String? = null,
) : SQLiteOpenHelper(app, "amber.db", null, 3) {
    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        schema(db)
        importLegacy(db)
    }

    private fun schema(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE networks (
            profile_key TEXT PRIMARY KEY NOT NULL,
            device_name TEXT NOT NULL,
            start_url TEXT,
            auto_connect INTEGER NOT NULL DEFAULT 0 CHECK(auto_connect IN (0, 1))
        )""")
        db.execSQL("""CREATE TABLE app_state (
            id INTEGER PRIMARY KEY CHECK(id = 1),
            active_network TEXT NOT NULL REFERENCES networks(profile_key),
            last_netbird TEXT NOT NULL REFERENCES networks(profile_key)
        )""")
        // SQLite assigns the next position on insert. Editing or removing a
        // single bookmark never requires renumbering or rewriting its peers.
        db.execSQL("""CREATE TABLE sites (
            position INTEGER PRIMARY KEY,
            network TEXT NOT NULL REFERENCES networks(profile_key),
            name TEXT NOT NULL, url TEXT NOT NULL, site_key TEXT NOT NULL,
            UNIQUE(network, site_key)
        )""")
    }

    private fun importLegacy(db: SQLiteDatabase) {
        val pref = app.getSharedPreferences("amber_settings", Context.MODE_PRIVATE)
        val old = app.getSharedPreferences("hc_hosts", Context.MODE_PRIVATE)
        val saved = managementOrigin(pref.getString("management_url", "").orEmpty())
        // The pre-SQLite app also used the public URL as an unset placeholder.
        // Existing v1/v2 databases already contain their actual server.
        val server = when {
            legacyOrigin != null && (saved == null || saved == DEFAULT_NETBIRD) -> legacyOrigin
            else -> saved ?: DEFAULT_NETBIRD
        }
        val device = pref.getString("device_name", null)?.trim().orEmpty().ifBlank { "Amber Android" }
        val sites = runCatching { JSONArray(pref.getString("internal_services", "[]")) }.getOrDefault(JSONArray())
        val bookmarks = (0 until sites.length()).mapNotNull { i ->
            val item = sites.optJSONObject(i) ?: return@mapNotNull null
            val name = item.optString("name").trim()
            val url = item.optString("url").trim()
            if (name.isEmpty() || url.isEmpty()) null else InternalService(name, url)
        }
        val pc = oldComputer(listOf(
            pref.getString("workspace_ip", null),
            if (old.getBoolean("useAgent", true)) old.getString("ip", null) else null,
            old.getString("fileIp", null),
        ), bookmarks)
        insertProfile(db, server, device, importComputers(bookmarks, pc), pref.getBoolean("auto_connect", false))
        setInitialNetwork(db, server)
    }

    private fun insertProfile(db: SQLiteDatabase, server: String, device: String, imported: ImportedSites, auto: Boolean) {
        db.execSQL("INSERT INTO networks(profile_key,device_name,start_url,auto_connect) VALUES(?,?,?,?)",
            arrayOf<Any?>(server, device, imported.start, if (auto) 1 else 0))
        imported.sites.forEach { insertSite(db, server, it) }
    }

    private fun setInitialNetwork(db: SQLiteDatabase, server: String) {
        db.execSQL("INSERT INTO app_state VALUES(1,?,?)", arrayOf<Any?>(server, server))
    }

    // The original application ID contained NetBird profiles only. Keep the
    // active profile and its preference. No new profile inherits its login.
    // SQLiteOpenHelper commits the schema, data and version together.
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion in 1..2 && newVersion == 3)
        val (active, auto) = db.rawQuery("SELECT active_network,auto_connect FROM app_state WHERE id=1", null).use {
            check(it.moveToFirst())
            it.getString(0) to (it.getInt(1) == 1)
        }
        data class Saved(val server: String, val name: String, val imported: ImportedSites)
        val query = if (oldVersion == 1) "SELECT management,device_name,web_port,selected_ip FROM networks"
            else "SELECT management,device_name,start_url FROM networks"
        val profiles = buildList {
            db.rawQuery(query, null).use { cursor ->
                while (cursor.moveToNext()) {
                    val server = cursor.getString(0)
                    val sites = readSites(db, server)
                    val imported = if (oldVersion == 1) {
                        val port = cursor.getInt(2)
                        val pcs = buildMap {
                            db.rawQuery("SELECT ip,port FROM computers WHERE network=? ORDER BY ip", arrayOf(server)).use {
                                while (it.moveToNext()) put(it.getString(0), if (it.isNull(1)) port else it.getInt(1))
                            }
                        }
                        importComputers(sites, cursor.getString(3), port, pcs)
                    } else {
                        // Keep the first name and original order for each URL, per profile.
                        ImportedSites(cursor.getString(2), sites.distinctBy { it.key })
                    }
                    add(Saved(server, cursor.getString(1), imported))
                }
            }
        }
        db.execSQL("DROP TABLE app_state")
        db.execSQL("DROP TABLE sites")
        if (oldVersion == 1) db.execSQL("DROP TABLE computers")
        db.execSQL("DROP TABLE networks")
        schema(db)
        profiles.forEach { insertProfile(db, it.server, it.name, it.imported, auto && it.server == active) }
        setInitialNetwork(db, active)
    }

    companion object {
        fun readSites(db: SQLiteDatabase, network: String): List<InternalService> = buildList {
            db.rawQuery("SELECT name,url FROM sites WHERE network=? ORDER BY position", arrayOf(network)).use {
                while (it.moveToNext()) add(InternalService(it.getString(0), it.getString(1)))
            }
        }

        fun insertSite(db: SQLiteDatabase, network: String, item: InternalService) {
            db.execSQL("INSERT INTO sites(network,name,url,site_key) VALUES(?,?,?,?)",
                arrayOf<Any?>(network, item.name, item.url, item.key))
        }
    }
}
