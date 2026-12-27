package net.hostspal.android.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** The configuration as one JSON file, plus one text file per downloaded list. */
object ConfigStore {
    private const val TAG = "HostsPal"
    private lateinit var file: File
    private lateinit var listDir: File
    private val _config = MutableStateFlow(Config())
    val config: StateFlow<Config> get() = _config

    @Synchronized
    fun init(context: Context) {
        if (::file.isInitialized) return
        file = File(context.filesDir, "config.json")
        listDir = File(context.filesDir, "lists").apply { mkdirs() }
        _config.value = load()
    }

    private fun load(): Config = try {
        if (file.exists()) {
            val o = JSONObject(file.readText())
            Config.fromJson(o).also { if (o.optInt("version", 1) < Config.VERSION) save(it) }   // migrate once
        } else Config()
    } catch (e: Exception) {
        Log.w(TAG, "config.json unreadable, using defaults", e)
        runCatching { file.copyTo(File(file.parentFile, "config.json.broken"), overwrite = true) }
        Config()
    }

    @Synchronized
    fun update(change: (Config) -> Config) {
        val next = change(_config.value)
        if (next == _config.value) return
        _config.value = next
        save(next)
    }

    private fun save(c: Config) {
        val tmp = File(file.parentFile, "config.json.tmp")
        try {
            FileOutputStream(tmp).use {
                it.write(c.toJson().toString(2).toByteArray())
                it.fd.sync()    // sync first: a power loss could leave an empty file
            }
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        } catch (e: IOException) {
            Log.e(TAG, "config.json could not be saved", e)     // e.g. storage full: the old file stays
        }
    }

    // --- downloaded lists ---

    fun listFile(sourceId: String): File = File(listDir, "$sourceId.txt")

    /** Removes list files of sources that no longer exist. */
    fun cleanUpLists() {
        val ids = _config.value.sources.map { "${it.id}.txt" }.toSet()
        listDir.listFiles()?.filter { it.name !in ids }?.forEach { it.delete() }
    }

    // --- export / import ---

    fun exportJson(): String {
        // The list status belongs to this phone
        val c = _config.value
        return c.copy(sources = c.sources.map { it.copy(lastUpdated = 0, entryCount = 0, lastError = null) })
            .toJson().toString(2)
    }

    /** Replaces the configuration; throws if the text is not valid. */
    fun importJson(text: String) {
        val o = JSONObject(text)
        require(o.has("sources") || o.has("entries")) { "No HostsPal configuration" }
        val imported = Config.fromJson(o)
        update { imported }
        cleanUpLists()
    }
}
