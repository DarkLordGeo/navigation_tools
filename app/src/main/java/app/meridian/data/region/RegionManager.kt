package app.meridian.data.region

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

enum class Dataset(val label: String, val file: String) {
    MAP("Map tiles", "map.pmtiles"),
    PLACES("Places & villages", "places.sqlite"),
    ROUTING("Roads & paths (routing)", "graph"),
    ELEVATION("Terrain elevation", "dem.bin"),
}

data class DatasetStatus(val dataset: Dataset, val installed: Boolean, val bytes: Long)

data class RegionInfo(
    val id: String,
    val name: String,
    val version: String,
    val west: Double, val south: Double, val east: Double, val north: Double,
    val attribution: List<String>,
)

data class RegionState(
    val region: RegionInfo? = null,
    val datasets: List<DatasetStatus> = Dataset.entries.map { DatasetStatus(it, false, 0) },
) {
    val installedCount get() = datasets.count { it.installed }
    val complete get() = datasets.all { it.installed }
    fun has(d: Dataset) = datasets.first { it.dataset == d }.installed
}

sealed interface InstallProgress {
    data object Idle : InstallProgress
    data class Running(val step: String, val bytes: Long, val total: Long?) : InstallProgress
    data class Failed(val message: String) : InstallProgress
    data class Done(val message: String) : InstallProgress
}

/**
 * Owns the on-device regional data. A region package is a ZIP (or an unpacked folder) containing
 * manifest.json plus any of: map.pmtiles, places.sqlite, graph/ (GraphHopper), dem.bin.
 * Packages are unpacked into a staging folder, validated, and only then swapped in, so a failed
 * or cancelled install never leaves a half-written region behind.
 *
 * Network is used only by [downloadAndInstall], which runs solely when the user starts it.
 */
class RegionManager(private val context: Context) {
    val root: File = File(context.filesDir, "regions")
    val regionDir: File = File(root, "active")
    /** Folder reachable by `adb push` and file managers for sideloading packages. */
    val importDir: File? = context.getExternalFilesDir("import")

    private val _state = MutableStateFlow(scan())
    val state: StateFlow<RegionState> = _state.asStateFlow()
    private val _progress = MutableStateFlow<InstallProgress>(InstallProgress.Idle)
    val progress: StateFlow<InstallProgress> = _progress.asStateFlow()

    fun file(d: Dataset) = File(regionDir, d.file)

    fun refresh() { _state.value = scan() }

    private fun scan(): RegionState {
        val manifest = File(regionDir, "manifest.json")
        val info = if (manifest.isFile) runCatching { parseManifest(manifest.readText()) }.getOrNull() else null
        return RegionState(
            region = info,
            datasets = Dataset.entries.map { d ->
                val f = File(regionDir, d.file)
                val ok = when (d) {
                    Dataset.ROUTING -> File(f, "properties").isFile && File(f, "nodes").isFile && File(f, "edges").isFile
                    else -> f.isFile && f.length() > 0
                }
                DatasetStatus(d, info != null && ok, if (ok) sizeOf(f) else 0)
            },
        )
    }

    private fun sizeOf(f: File): Long = if (f.isDirectory) f.walkTopDown().filter { it.isFile }.sumOf { it.length() } else f.length()

    /** Packages waiting in the sideload folder (ZIPs or unpacked folders with a manifest). */
    fun pendingImports(): List<File> = importDir?.listFiles()?.filter {
        (it.isFile && it.name.endsWith(".zip")) || File(it, "manifest.json").isFile
    }?.sortedByDescending { it.lastModified() } ?: emptyList()

    suspend fun installFromUri(uri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        guard {
            val total = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length.takeIf { l -> l > 0 } }
            context.contentResolver.openInputStream(uri)?.use { installZip(it, total) } ?: error("Cannot open the selected file")
        }
    }

    suspend fun installFromFile(file: File): Result<Unit> = withContext(Dispatchers.IO) {
        guard {
            if (file.isDirectory) installFolder(file) else file.inputStream().use { installZip(it, file.length()) }
        }
    }

    /** Explicit, user-initiated one-time download of a region package from [url]. */
    suspend fun downloadAndInstall(url: String): Result<Unit> = withContext(Dispatchers.IO) {
        guard {
            require(url.startsWith("https://") || url.startsWith("http://")) { "Enter a full http(s) URL" }
            val tmp = File(context.cacheDir, "download.zip")
            val conn = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 20_000; readTimeout = 60_000 }
            try {
                if (conn.responseCode !in 200..299) error("Server answered ${conn.responseCode}")
                val total = conn.contentLengthLong.takeIf { it > 0 }
                conn.inputStream.use { input -> tmp.outputStream().use { out -> copy(input, out, "Downloading", total) } }
            } finally { conn.disconnect() }
            tmp.inputStream().use { installZip(it, tmp.length()) }
            tmp.delete()
        }
    }

    suspend fun remove(d: Dataset? = null) = withContext(Dispatchers.IO) {
        if (d == null) regionDir.deleteRecursively() else file(d).deleteRecursively()
        refresh()
        _progress.value = InstallProgress.Done(if (d == null) "Region removed" else "${d.label} removed")
    }

    fun dismissProgress() { _progress.value = InstallProgress.Idle }

    private inline fun guard(block: () -> Unit): Result<Unit> = try {
        block()
        refresh()
        _progress.value = InstallProgress.Done("Installed ${state.value.region?.name ?: "region"} · ${state.value.installedCount}/4 datasets")
        Result.success(Unit)
    } catch (e: Throwable) {
        File(root, "staging").deleteRecursively()
        _progress.value = InstallProgress.Failed(e.message ?: e.javaClass.simpleName)
        Result.failure(e)
    }

    private fun installZip(input: InputStream, total: Long?) {
        val staging = File(root, "staging").apply { deleteRecursively(); mkdirs() }
        val counting = CountingStream(input) { _progress.value = InstallProgress.Running("Unpacking", it, total) }
        ZipInputStream(counting.buffered()).use { zip ->
            val base = staging.canonicalPath + File.separator
            while (true) {
                val e = zip.nextEntry ?: break
                val out = File(staging, e.name)
                require(out.canonicalPath.startsWith(base)) { "Unsafe path in package: ${e.name}" }
                if (e.isDirectory) out.mkdirs() else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { zip.copyTo(it, 1 shl 16) }
                }
            }
        }
        // Accept packages that wrap everything in one top-level folder.
        val content = if (File(staging, "manifest.json").isFile) staging
            else staging.listFiles()?.singleOrNull { File(it, "manifest.json").isFile } ?: error("manifest.json missing")
        commit(content, staging)
    }

    private fun installFolder(dir: File) {
        val staging = File(root, "staging").apply { deleteRecursively(); mkdirs() }
        _progress.value = InstallProgress.Running("Copying", 0, null)
        dir.copyRecursively(staging, overwrite = true)
        commit(staging, staging)
    }

    private fun commit(content: File, staging: File) {
        _progress.value = InstallProgress.Running("Verifying", 0, null)
        val info = parseManifest(File(content, "manifest.json").readText())
        File(content, Dataset.PLACES.file).takeIf { it.isFile }?.let { verifySqlite(it) }
        File(content, Dataset.ELEVATION.file).takeIf { it.isFile }?.let { requireNotNull(DemGrid.open(it)) { "Elevation grid is damaged" } }
        File(content, Dataset.MAP.file).takeIf { it.isFile }?.let { f ->
            val magic = f.inputStream().use { s -> ByteArray(7).also { s.read(it) } }
            require(String(magic) == "PMTiles") { "Map file is not a PMTiles archive" }
        }
        // Keep datasets from the existing install of the same region that the package omits.
        val old = File(regionDir, "manifest.json").takeIf { it.isFile }?.let { runCatching { parseManifest(it.readText()) }.getOrNull() }
        if (old?.id == info.id) {
            Dataset.entries.forEach { d ->
                val src = File(regionDir, d.file); val dst = File(content, d.file)
                if (src.exists() && !dst.exists()) src.renameTo(dst)
            }
        }
        regionDir.deleteRecursively()
        if (!content.renameTo(regionDir)) {
            content.copyRecursively(regionDir, overwrite = true)
        }
        staging.deleteRecursively()
    }

    private fun verifySqlite(f: File) {
        val db = android.database.sqlite.SQLiteDatabase.openDatabase(f.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY)
        db.use { it.rawQuery("SELECT COUNT(*) FROM place", null).use { c -> require(c.moveToFirst() && c.getInt(0) > 0) { "Places database is empty" } } }
    }

    private fun copy(input: InputStream, out: java.io.OutputStream, step: String, total: Long?) {
        val buf = ByteArray(1 shl 16)
        var n = 0L
        var last = 0L
        while (true) {
            val r = input.read(buf); if (r < 0) break
            out.write(buf, 0, r); n += r
            if (n - last > 1 shl 20) { last = n; _progress.value = InstallProgress.Running(step, n, total) }
        }
    }

    private class CountingStream(private val s: InputStream, private val onCount: (Long) -> Unit) : InputStream() {
        private var n = 0L
        private var last = 0L
        override fun read(): Int = s.read().also { if (it >= 0) bump(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = s.read(b, off, len).also { if (it > 0) bump(it.toLong()) }
        private fun bump(k: Long) { n += k; if (n - last > 1 shl 20) { last = n; onCount(n) } }
        override fun close() = s.close()
    }

    companion object {
        fun parseManifest(json: String): RegionInfo {
            val o = JSONObject(json)
            val b = o.getJSONArray("bbox")
            val attr = o.optJSONArray("attribution")
            return RegionInfo(
                id = o.getString("id"),
                name = o.getString("name"),
                version = o.optString("version"),
                west = b.getDouble(0), south = b.getDouble(1), east = b.getDouble(2), north = b.getDouble(3),
                attribution = (0 until (attr?.length() ?: 0)).map { attr!!.getString(it) },
            )
        }
    }
}
