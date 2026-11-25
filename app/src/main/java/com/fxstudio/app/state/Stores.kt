package com.fxstudio.app.state

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

private val json = Json { ignoreUnknownKeys = true; prettyPrint = false; encodeDefaults = true }

/** Persists the rack state as JSON in the app's private storage, debounced (sliders move fast). */
class StateStore(private val file: File, private val scope: CoroutineScope) {
    private var job: Job? = null

    fun load(): PersistedState = runCatching {
        if (file.exists()) json.decodeFromString(PersistedState.serializer(), file.readText()) else PersistedState()
    }.getOrDefault(PersistedState())

    @Synchronized
    fun save(state: PersistedState) {
        job?.cancel()
        job = scope.launch(Dispatchers.IO) {
            delay(400)
            writeAtomic(file, json.encodeToString(PersistedState.serializer(), state))
        }
    }
}

internal fun writeAtomic(file: File, text: String) {
    file.parentFile?.mkdirs()
    val tmp = File(file.parentFile, file.name + ".tmp")
    tmp.writeText(text)
    moveReplacing(tmp, file)
}

/**
 * Renames [from] over [to], replacing it. File.renameTo does not replace an existing file on Windows
 * (desktop app), so every "write tmp, then rename" save goes through here.
 */
internal fun moveReplacing(from: File, to: File): Boolean {
    if (from.renameTo(to)) return true
    if (runCatching { java.nio.file.Files.move(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) }.isSuccess) return true
    // Windows: a file still memory-mapped (the DJ track cache right after decoding) cannot be renamed,
    // but it can be read: copy it and leave the old one for the cache cleanup.
    return runCatching {
        // plain streams: Files.copy uses CopyFileEx, which Windows refuses while the file is open for writing
        val tmp = File(to.parentFile, to.name + ".copy")
        from.inputStream().use { i -> tmp.outputStream().use { o -> i.copyTo(o, 1 shl 20) } }
        if (!tmp.renameTo(to)) { to.delete(); check(tmp.renameTo(to)) }
        from.delete()
        true
    }.getOrDefault(false)
}

/**
 * Local preset storage (JSON file). Factory presets are seeded on first use and can be edited,
 * renamed or deleted like any other; "restaurar padrões" re-creates them.
 */
class PresetRepository(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val serializer = ListSerializer(Preset.serializer())

    fun list(): List<Preset> {
        if (!file.exists()) {
            val seeded = FactoryPresets.all
            write(seeded)
            return seeded
        }
        return runCatching { json.decodeFromString(serializer, file.readText()) }.getOrElse { FactoryPresets.all }
    }

    fun save(p: Preset): List<Preset> {
        val all = list().filterNot { it.id == p.id } + p
        write(all)
        return all
    }

    fun rename(id: String, name: String): List<Preset> {
        val clean = name.trim().take(40)
        if (clean.isEmpty()) return list()
        val all = list().map { if (it.id == id) it.copy(name = clean) else it }
        write(all)
        return all
    }

    fun delete(id: String): List<Preset> {
        val all = list().filterNot { it.id == id }
        write(all)
        return all
    }

    fun duplicate(id: String): List<Preset> {
        val src = list().firstOrNull { it.id == id } ?: return list()
        val copy = src.copy(id = newId(), name = uniqueName("${src.name} (cópia)"), builtIn = false, createdAt = clock())
        return save(copy)
    }

    /** Re-creates the factory presets (user presets are kept). */
    fun restoreDefaults(): List<Preset> {
        val factoryIds = FactoryPresets.all.map { it.id }.toSet()
        val user = list().filterNot { it.id in factoryIds }
        val all = FactoryPresets.all + user
        write(all)
        return all
    }

    fun newId(): String = "u" + clock().toString(36) + (0..999).random().toString(36)

    fun uniqueName(base: String): String {
        val names = list().map { it.name }.toSet()
        if (base !in names) return base
        var i = 2
        while ("$base $i" in names) i++
        return "$base $i"
    }

    private fun write(all: List<Preset>) = writeAtomic(file, json.encodeToString(serializer, all))
}
