package io.github.glugchik.listentogether.library

import android.util.AtomicFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Хранение библиотеки в файле `library.json` в личной папке приложения
 * (другие приложения её не видят, в резервные копии она не попадает).
 *
 * Пишем «атомарно»: если телефон выключится посреди записи, останется старая версия, а не обрывок.
 */
class LibraryFile(dir: File, private val scope: CoroutineScope) {
    private val file = AtomicFile(File(dir, "library.json"))
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val io = Dispatchers.IO.limitedParallelism(1)
    private var pending: Job? = null

    fun load(): LibraryData = runCatching {
        json.decodeFromString(LibraryData.serializer(), file.readFully().decodeToString())
    }.getOrDefault(LibraryData())

    /** Сохраняем не чаще раза в полсекунды — при частых изменениях пишется только последнее. */
    fun save(data: LibraryData) {
        pending?.cancel()
        pending = scope.launch(io) {
            delay(500)
            val bytes = json.encodeToString(LibraryData.serializer(), data).encodeToByteArray()
            val out = file.startWrite()
            try {
                out.write(bytes)
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
            }
        }
    }
}
