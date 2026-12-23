package io.github.fenyx.nebula.engine.internal

import android.content.Context
import com.limelight.computers.ComputerDatabaseManager
import com.limelight.nvstream.http.ComputerDetails

/** Persistence for saved hosts; the real one shares V+'s computer database and pair-name map. */
interface HostStore {
    fun all(): List<ComputerDetails>
    fun save(details: ComputerDetails)
    fun delete(details: ComputerDetails)
    fun pairName(uuid: String): String
    fun savePairName(uuid: String, pairName: String)
    /** Hosts the user removed; discovery leaves them out until they are added again. */
    fun removed(): Set<String>
    fun setRemoved(uuid: String, removed: Boolean)
    /** The host's last app list (JSON), shown while it can't be reached; null when none is saved. */
    fun appList(uuid: String): String?
    /** Saves [json] as the host's last app list; null deletes it. */
    fun saveAppList(uuid: String, json: String?)
}

class DatabaseHostStore(context: Context) : HostStore {
    private val appContext = context.applicationContext
    private val pairNames = appContext.getSharedPreferences(PAIR_NAME_PREFS, Context.MODE_PRIVATE)
    private val appLists = appContext.getSharedPreferences(APP_LIST_PREFS, Context.MODE_PRIVATE)
    private val removedHosts = appContext.getSharedPreferences(REMOVED_PREFS, Context.MODE_PRIVATE)
    private val lock = Any()

    private inline fun <T> withDb(block: (ComputerDatabaseManager) -> T): T = synchronized(lock) {
        val db = ComputerDatabaseManager(appContext)
        try {
            block(db)
        } finally {
            db.close()
        }
    }

    override fun all(): List<ComputerDetails> = withDb { it.getAllComputers() }

    override fun save(details: ComputerDetails) {
        withDb { it.updateComputer(details) }
    }

    override fun delete(details: ComputerDetails) {
        withDb { it.deleteComputer(details) }
    }

    override fun pairName(uuid: String): String = pairNames.getString(uuid, "") ?: ""

    override fun savePairName(uuid: String, pairName: String) {
        pairNames.edit().putString(uuid, pairName).apply()
    }

    override fun removed(): Set<String> = removedHosts.all.keys.toSet()

    override fun setRemoved(uuid: String, removed: Boolean) {
        removedHosts.edit().apply { if (removed) putBoolean(uuid, true) else remove(uuid) }.apply()
    }

    override fun appList(uuid: String): String? = appLists.getString(uuid, null)

    override fun saveAppList(uuid: String, json: String?) {
        appLists.edit().apply { if (json == null) remove(uuid) else putString(uuid, json) }.apply()
    }

    private companion object {
        const val PAIR_NAME_PREFS = "pair_name_map"
        const val APP_LIST_PREFS = "nebula_app_lists"
        const val REMOVED_PREFS = "nebula_removed_hosts"
    }
}
