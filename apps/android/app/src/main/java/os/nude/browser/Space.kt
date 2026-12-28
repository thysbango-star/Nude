package os.nude.browser

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.util.Base64
import android.webkit.CookieManager
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Nude and The Space (Rovian's picture playground), working together.
 *
 * Long-press a picture on a page and choose Make with The Space: Nude fetches that one picture and hands it to
 * The Space to start from. Selected words reach The Space through Android's own text menu (Make in The Space).
 * The Space opens its web pages in Nude. Nothing is sent anywhere else.
 */
object Space {
    const val PACKAGE = "com.rovian.space"
    /** Where The Space can be downloaded (with BootUp and Rovian Workspace). */
    const val DOWNLOAD = "https://github.com/thysbango-star/FORMA/releases/tag/latest"
    private const val MAX_BYTES = 15 * 1024 * 1024

    fun installed(ctx: Context) = runCatching { ctx.packageManager.getLaunchIntentForPackage(PACKAGE) != null }.getOrDefault(false)

    class Picture(val file: File, val mime: String)

    /**
     * Fetches the picture at [src] (an http(s) or data: address) into Nude's cache, with the page's cookies for
     * a normal tab and none for a private one. Returns null if it isn't a picture or can't be fetched.
     */
    suspend fun fetch(ctx: Context, src: String, page: String?, userAgent: String, private: Boolean): Picture? = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(ctx.cacheDir, "shared").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
            if (src.startsWith("data:image/", ignoreCase = true)) {
                val mime = src.substring(5, src.indexOf(';').takeIf { it > 0 } ?: return@runCatching null)
                if (!src.contains(";base64,")) return@runCatching null
                val bytes = Base64.decode(src.substringAfter(";base64,"), Base64.DEFAULT)
                if (bytes.size > MAX_BYTES) return@runCatching null
                return@runCatching Picture(File(dir, "picture.${ext(mime)}").apply { writeBytes(bytes) }, mime)
            }
            if (!src.startsWith("https://") && !src.startsWith("http://")) return@runCatching null
            val c = (URL(src).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000; readTimeout = 20_000; instanceFollowRedirects = true
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept", "image/*")
                page?.takeIf { it.startsWith("http") }?.let { setRequestProperty("Referer", it) }
                if (!private) CookieManager.getInstance().getCookie(src)?.let { setRequestProperty("Cookie", it) }
            }
            try {
                if (c.responseCode !in 200..299) return@runCatching null
                val mime = c.contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
                if (!mime.startsWith("image/") || mime == "image/svg+xml") return@runCatching null
                if (c.contentLengthLong > MAX_BYTES) return@runCatching null
                val file = File(dir, "picture.${ext(mime)}")
                c.inputStream.use { input -> file.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16); var total = 0L
                    while (true) { val n = input.read(buf); if (n < 0) break; total += n; if (total > MAX_BYTES) return@runCatching null; out.write(buf, 0, n) }
                } }
                Picture(file, mime)
            } finally { c.disconnect() }
        }.getOrNull()
    }

    /** Hands a fetched picture to The Space. */
    fun send(ctx: Context, p: Picture): Boolean {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", p.file)
        val i = Intent(Intent.ACTION_SEND).setPackage(PACKAGE).setType(p.mime)
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        i.clipData = ClipData.newRawUri("", uri)
        return runCatching { ctx.startActivity(i) }.isSuccess
    }

    private fun ext(mime: String) = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; "image/gif" -> "gif"; "image/avif" -> "avif"; else -> "jpg" }
}
