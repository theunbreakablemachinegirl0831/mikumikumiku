package mmm.app.sori

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Where 소리도감+'s web files come from.
 *
 * The web app is someone else's work and is not kept in this repository, so it reaches the phone
 * one of two ways: imported by the listener from the 소리도감+ ZIP they were given (kept in the
 * app's own files), or, in a local build, placed in `assets/www` (ignored by git). An imported
 * copy wins, so a newer version can be brought in without a new build.
 *
 * The bundle is flat - the server only serves top-level names - so only the files directly in the
 * ZIP's folder that holds `index.html` are taken; anything in a subfolder is left out.
 */
class SoriBundle(private val context: Context) {

    /**
     * What is installed, or null when there is nothing to show yet. [installedAt] tells two
     * imports of the same version apart, so the page reloads after either.
     */
    data class Info(val version: String?, val imported: Boolean, val installedAt: Long)

    private val dir = File(context.filesDir, DIR)
    private val _info = MutableStateFlow(readInfo())
    val info: StateFlow<Info?> = _info.asStateFlow()

    /** Opens one top-level file, or null when it is not in the bundle. */
    fun open(name: String): InputStream? {
        if (!isSafeName(name)) return null
        val file = File(dir, name)
        if (File(dir, INDEX).isFile) return if (file.isFile) FileInputStream(file) else null
        return try {
            context.assets.open("$ASSETS/$name")
        } catch (e: Exception) {
            null
        }
    }

    private fun readInfo(): Info? {
        val imported = File(dir, INDEX).isFile
        val bundled = !imported && hasAsset(INDEX)
        if (!imported && !bundled) return null
        val sw = runCatching { open("sw.js")?.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
        val version = sw?.let { VERSION.find(it)?.groupValues?.get(1) }
        return Info(version, imported, if (imported) File(dir, INDEX).lastModified() else 0L)
    }

    private fun hasAsset(name: String): Boolean = try {
        context.assets.open("$ASSETS/$name").close()
        true
    } catch (e: Exception) {
        false
    }

    /**
     * Takes the web files out of the ZIP at [uri] and installs them in place of any earlier
     * import. A failure carries a sentence to show the listener.
     *
     * Read twice: once to find the folder with `index.html` and `app.js`, once to copy that
     * folder's files. Nothing is replaced until the whole copy has worked.
     */
    suspend fun import(uri: Uri): Result<Info> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val names = mutableListOf<String>()
            resolver.openInputStream(uri)?.use { raw ->
                ZipInputStream(raw).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        if (!entry.isDirectory) names += entry.name.replace('\\', '/')
                        if (names.size > MAX_ENTRIES) error("ZIP 안에 파일이 너무 많다.")
                    }
                }
            } ?: error("파일을 열지 못했다.")
            val root = names
                .filter { it.substringAfterLast('/') == INDEX }
                .map { it.substringBeforeLast('/', "") }
                .filter { folder -> names.contains(join(folder, "app.js")) }
                // The shallowest match: the web app itself, not a copy nested deeper inside.
                .minByOrNull { it.count { c -> c == '/' } }
                ?: error("이 ZIP에서 소리도감+ 웹 파일(index.html, app.js)을 찾지 못했다.")

            val staging = File(context.filesDir, "$DIR.new").apply {
                deleteRecursively()
                mkdirs()
            }
            var total = 0L
            var count = 0
            resolver.openInputStream(uri)?.use { raw ->
                ZipInputStream(raw).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        if (entry.isDirectory) continue
                        val path = entry.name.replace('\\', '/')
                        val folder = path.substringBeforeLast('/', "")
                        val name = path.substringAfterLast('/')
                        if (folder != root || !isSafeName(name)) continue
                        File(staging, name).outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            var size = 0L
                            while (true) {
                                val n = zip.read(buf)
                                if (n < 0) break
                                size += n
                                total += n
                                if (size > MAX_FILE_BYTES || total > MAX_TOTAL_BYTES) error("ZIP 안의 파일이 너무 크다.")
                                out.write(buf, 0, n)
                            }
                        }
                        count++
                    }
                }
            } ?: error("파일을 열지 못했다.")
            if (!File(staging, INDEX).isFile || !File(staging, "app.js").isFile) {
                staging.deleteRecursively()
                error("웹 파일을 다 꺼내지 못했다.")
            }
            dir.deleteRecursively()
            if (!staging.renameTo(dir)) {
                staging.deleteRecursively()
                error("웹 파일을 저장하지 못했다.")
            }
            readInfo()!!.also { _info.value = it }
        }.onFailure {
            File(context.filesDir, "$DIR.new").deleteRecursively()
        }
    }

    companion object {
        private const val DIR = "sori-www"
        private const val ASSETS = "www"
        private const val INDEX = "index.html"
        private const val MAX_ENTRIES = 5_000
        private const val MAX_FILE_BYTES = 16L * 1024 * 1024
        private const val MAX_TOTAL_BYTES = 96L * 1024 * 1024
        private val VERSION = Regex("""sori-dogam-shell-v([0-9][0-9A-Za-z.\-]*)""")
        private val NAME = Regex("""[A-Za-z0-9][A-Za-z0-9._\-]{0,127}""")

        /** A plain top-level file name: no folders, no "..", nothing hidden. */
        fun isSafeName(name: String): Boolean = NAME.matches(name) && ".." !in name

        private fun join(folder: String, name: String) = if (folder.isEmpty()) name else "$folder/$name"
    }
}
