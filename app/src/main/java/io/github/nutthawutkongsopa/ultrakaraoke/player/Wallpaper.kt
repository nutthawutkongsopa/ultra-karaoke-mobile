package io.github.nutthawutkongsopa.ultrakaraoke.player

import android.app.Activity
import android.app.Presentation
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.View
import android.view.WindowManager
import android.webkit.MimeTypeMap
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer

/**
 * An HTML page as the background of the stage. It plays in a WebView on a display that exists only in this app, and
 * every picture of it goes to the player, which draws it behind the words. `script` runs before the page's own.
 * For the UI thread.
 */
class Wallpaper(activity: Activity, file: File, private val script: String) {
    private val folder = file.canonicalFile.parentFile!!
    private val name = file.name
    private val thread = HandlerThread("wallpaper").apply { start() }
    private val reader = ImageReader.newInstance(WIDTH, HEIGHT, PixelFormat.RGBA_8888, 3)
    private val display: VirtualDisplay = activity.getSystemService(DisplayManager::class.java).createVirtualDisplay(
        "wallpaper", WIDTH, HEIGHT, DENSITY, reader.surface,
        DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION)
    private var web: WebView? = null
    private var window: Presentation? = null

    init {
        reader.setOnImageAvailableListener({ r ->
            r.acquireLatestImage()?.use { picture(it.planes[0].buffer, it.planes[0].rowStride, it.width, it.height) }
        }, Handler(thread.looper))
        try {
            window = Presentation(activity, display.display).apply {
                // the keys and touches stay with the player
                this.window!!.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
                setContentView(page(context).also { web = it })
                show()
            }
        } catch (e: Throwable) { // for one, a device without WebView
            close()
            throw e
        }
    }

    private fun page(c: Context) = WebView(c).apply {
        @Suppress("SetJavaScriptEnabled")
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        webViewClient = Client()
        // not before it has a size: pages measure the window as they start
        addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, left: Int, top: Int, right: Int, bottom: Int, l: Int, t: Int, r: Int, b: Int) {
                if (right <= left || bottom <= top) return
                removeOnLayoutChangeListener(this)
                loadUrl(SITE + android.net.Uri.encode(name))
            }
        })
    }

    /** What the page hears now: a JSON list. */
    fun hear(levels: String) {
        web?.evaluateJavascript("window.__hear && __hear($levels)", null)
    }

    fun close() {
        window?.dismiss()
        web?.destroy()
        web = null
        display.release()
        reader.setOnImageAvailableListener(null, null)
        // the thread may be busy with a picture of it
        Handler(thread.looper).post { reader.close(); thread.quitSafely() }
    }

    private inner class Client : WebViewClient() {
        /** The page's own address leads to its folder, and to nothing outside. */
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            if (request.url.host != HOST) return null
            val file = File(folder, request.url.path.orEmpty()).canonicalFile
            if (!file.isFile || !file.path.startsWith(folder.path + "/")) return WebResourceResponse("text/plain", null, 404, "Not Found", null, ByteArrayInputStream(ByteArray(0)))
            if (request.isForMainFrame) return WebResourceResponse("text/html", null, ByteArrayInputStream(withScript(file)))
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: when (file.extension.lowercase()) {
                "js", "mjs" -> "text/javascript"
                "json" -> "application/json"
                "wasm" -> "application/wasm"
                else -> "application/octet-stream"
            }
            return part(file, mime, request.requestHeaders.entries.find { it.key.equals("range", true) }?.value)
        }

        override fun onPageFinished(view: WebView, url: String) {
            val settings = runCatching { JSONObject(File(folder, "project.json").readText().trimStart('\uFEFF')).getJSONObject("general").getJSONObject("properties") }.getOrDefault(JSONObject())
            view.evaluateJavascript("document.fonts.ready.then(() => __properties($settings))", null)
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            failed("HTML: crashed")
            close()
            return true // or Android ends the app
        }
    }

    /** Before the page's scripts, but after its doctype. As Latin-1, which leaves every byte as it is. */
    private fun withScript(file: File): ByteArray {
        val html = file.readText(Charsets.ISO_8859_1)
        val at = Regex("<head[^>]*>|<html[^>]*>|<!doctype[^>]*>", RegexOption.IGNORE_CASE).findAll(html.take(4096)).lastOrNull()?.range?.last?.plus(1) ?: 0
        return (html.take(at) + "<script>$script</script>" + html.drop(at)).toByteArray(Charsets.ISO_8859_1)
    }

    /** A video can only be moved to a moment when parts of it can be asked for. */
    private fun part(file: File, mime: String, range: String?): WebResourceResponse {
        val size = file.length()
        val (a, z) = range?.let { Regex("bytes=(\\d+)-(\\d*)").matchEntire(it) }?.destructured?.let { (a, z) -> a.toLong() to minOf(z.toLongOrNull() ?: Long.MAX_VALUE, size - 1) }
            ?.takeIf { it.first <= it.second } ?: return WebResourceResponse(mime, null, 200, "OK", mapOf("Accept-Ranges" to "bytes"), file.inputStream())
        val body = object : InputStream() {
            val from = file.inputStream().apply { channel.position(a) }
            var left = z - a + 1
            override fun read() = if (left <= 0) -1 else from.read().also { left-- }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (left <= 0) return -1
                return from.read(b, off, minOf(len.toLong(), left).toInt()).also { left -= it }
            }
            override fun close() = from.close()
        }
        return WebResourceResponse(mime, null, 206, "Partial Content", mapOf("Accept-Ranges" to "bytes", "Content-Range" to "bytes $a-$z/$size", "Content-Length" to "${z - a + 1}"), body)
    }

    companion object {
        private const val HOST = "wallpaper.localhost"
        private const val SITE = "https://$HOST/"
        /** Every picture is copied twice, so not larger than needed behind words. To the page it is 1280x720. */
        private const val WIDTH = 960
        private const val HEIGHT = 540
        private const val DENSITY = 120

        /** A new picture, `stride` bytes a row. */
        @JvmStatic external fun picture(pixels: ByteBuffer, stride: Int, width: Int, height: Int)

        /** It has ended by itself. */
        @JvmStatic external fun failed(why: String)
    }
}
