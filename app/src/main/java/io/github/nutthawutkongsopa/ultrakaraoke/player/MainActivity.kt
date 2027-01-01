package io.github.nutthawutkongsopa.ultrakaraoke.player

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.READ_EXTERNAL_STORAGE
import android.Manifest.permission.WRITE_EXTERNAL_STORAGE
import android.app.AlertDialog
import android.app.NativeActivity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.os.storage.StorageManager
import android.provider.Settings
import android.text.InputType
import android.util.Rational
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CompletableFuture

private var english = false

fun t(th: String, en: String) = if (english) en else th

fun isTv(c: Context) = c.getSystemService(UiModeManager::class.java).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION

/**
 * The window of the player, which is Rust and draws everything itself. It calls the `String` methods
 * here (through `rfd/src/lib.rs`) for what only Java can do; they block its thread until the answer.
 */
@Suppress("DEPRECATION") // the older APIs are the ones every supported version has
class MainActivity : NativeActivity() {
    private var dialog: AlertDialog? = null
    private var answer: CompletableFuture<String?>? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // some Wi-Fi chips drop broadcasts, which is how the phone remote looks for the player; ends with the app
        getSystemService(WifiManager::class.java)?.createMulticastLock("remote")?.acquire()
        if (checkSelfPermission(WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(READ_EXTERNAL_STORAGE, WRITE_EXTERNAL_STORAGE), 1)
        }
    }

    override fun onWindowFocusChanged(focused: Boolean) {
        super.onWindowFocusChanged(focused)
        if (focused) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
    }

    override fun onPause() {
        // NativeActivity now waits for the player's thread, which may be waiting for a dialog
        answer?.complete(null)
        dialog?.dismiss()
        super.onPause()
    }

    /** What is seen goes on in a small window above the other apps; what is only heard needs none. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val song = PlayOn.song
        // Android's own question about a permission counts as leaving too
        if (!song.playing || !song.seen || allowed?.isDone == false || !packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        pip(true) // before the window stops being the front one, or the player would rest
        val on = runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()) }.getOrDefault(false)
        if (on) playOn() else pip(false) // the user can forbid it
    }

    override fun onPictureInPictureModeChanged(on: Boolean, config: Configuration) {
        super.onPictureInPictureModeChanged(on, config)
        pip(on)
    }

    private fun playOn() = runCatching { startService(Intent(this, PlayOn::class.java)) }.isSuccess

    /** The song goes on behind other apps, but not on a TV that was turned off. */
    override fun onStop() {
        // (paused in the small window, it can still be told to go on)
        val on = (PlayOn.song.playing || PlayOn.on) && (!isTv(this) || getSystemService(PowerManager::class.java).isInteractive) && playOn()
        left(on)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (!isInPictureInPictureMode) stopService(Intent(this, PlayOn::class.java))
    }

    /** What plays now: `on` = "1", or "0" while paused; `seen` = "1": see `Song`; no title = nothing. */
    fun song(title: String, artist: String, on: String, seen: String): String? {
        runOnUiThread {
            PlayOn.now(Song(title, artist, on == "1", seen == "1"))
            if (on == "1" && isInPictureInPictureMode && !PlayOn.on) playOn() // the queue had ended there
        }
        return null
    }

    override fun onDestroy() {
        wifi.end()
        // winit ignores that the window is closed, and NativeActivity would wait here for its thread until the system gives up
        Process.killProcess(Process.myPid())
        super.onDestroy()
    }

    companion object {
        init {
            System.loadLibrary("ultra_karaoke") // NativeActivity loads it too, but the functions below need it known here
        }

        /** Tells the player that it is no longer seen; without `keep` it pauses. */
        @JvmStatic external fun left(keep: Boolean)

        /** The window is a small one above other apps, or no longer. */
        @JvmStatic external fun pip(on: Boolean)

        /** One of the numbers in `PlayOn`. */
        @JvmStatic external fun command(what: Int)
    }

    /** Show a dialog and wait for what it answers; null = closed without one. */
    private fun ask(build: (AlertDialog.Builder, (String?) -> Unit) -> AlertDialog): String? {
        val result = CompletableFuture<String?>()
        runOnUiThread {
            answer = result
            dialog = build(AlertDialog.Builder(this)) { result.complete(it); dialog?.dismiss() }.also { d ->
                d.setOnDismissListener { result.complete(null) }
            }
        }
        return result.get()
    }

    fun setEnglish(on: String): String? {
        english = on == "1"
        return null
    }

    /** The player has ended: close its window, and with it the process. */
    fun close(): String? {
        runOnUiThread { finish() }
        return null
    }

    /** "tv" or "phone", and this device's name, a line each. */
    fun device(): String {
        val name = Settings.Global.getString(contentResolver, "device_name") ?: Build.MODEL
        return (if (isTv(this)) "tv" else "phone") + "\n" + name
    }

    /** Hand an update of this app to the system, which asks the user (see InstallAnswer). Null or what went wrong. */
    fun installApk(path: String): String? = try {
        val installer = packageManager.packageInstaller
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
        installer.openSession(id).use { session ->
            session.openWrite("apk", 0, -1).use { out -> File(path).inputStream().use { it.copyTo(out) } }
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0 // the system adds the answer
            session.commit(PendingIntent.getBroadcast(this, 0, Intent(this, InstallAnswer::class.java), PendingIntent.FLAG_UPDATE_CURRENT or mutable).intentSender)
        }
        null
    } catch (e: Exception) {
        "${e.message}"
    }

    private var wallpaper: Wallpaper? = null

    /** Play the page `path` as the background; empty = none. */
    fun wallpaper(path: String, script: String): String? {
        runOnUiThread {
            wallpaper?.close()
            wallpaper = null
            if (path.isNotEmpty()) try {
                wallpaper = Wallpaper(this, File(path), script)
            } catch (e: Throwable) {
                Wallpaper.failed("WebView: ${e.message}")
            }
        }
        return null
    }

    /** What the music sounds like now, for that page. */
    fun hear(levels: String): String? {
        runOnUiThread { wallpaper?.hear(levels) }
        return null
    }

    private val wifi by lazy { OwnWifi(this) }
    private var allowed: CompletableFuture<Boolean>? = null

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        if (code == 2) allowed?.complete(checkSelfPermission(ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)
    }

    /** Make this device's own Wi-Fi. "on", its number for `ownWifiOff`, name, password and address, a line each; "refused"; or "error" and why. */
    fun ownWifi(password: String): String {
        if (checkSelfPermission(ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            val answer = CompletableFuture<Boolean>()
            runOnUiThread {
                allowed = answer
                requestPermissions(arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION), 2)
            }
            if (!answer.get()) return "refused"
        }
        return try {
            wifi.open(password)
        } catch (e: Exception) {
            "error\n" + when ((e as? OwnWifi.Failed)?.why) {
                OwnWifi.OFF -> t("กรุณาเปิด Wi-Fi ของเครื่องนี้ก่อน", "Turn this device's Wi-Fi on first")
                OwnWifi.IN_USE -> t("เครื่องนี้กำลังใช้ Wi-Fi Direct กับอย่างอื่น", "Wi-Fi Direct is in use for something else")
                WifiP2pManager.P2P_UNSUPPORTED -> t("เครื่องนี้ไม่มี Wi-Fi Direct", "This device has no Wi-Fi Direct")
                else -> "Wi-Fi Direct: ${e.message}"
            }
        }
    }

    fun ownWifiOff(number: String): String? {
        wifi.close(number.toInt())
        return null
    }

    /** `what`: "search", "link" or "stream". JSON as from yt-dlp, or its "error" and that error's class. */
    fun youtube(what: String, text: String): String = try {
        when (what) {
            "search" -> YouTube.search(text)
            "link" -> YouTube.link(text)
            else -> YouTube.stream(text)
        }
    } catch (e: Throwable) { // the extractor meets a page it does not know
        JSONObject().put("error", "${e.javaClass.simpleName}: ${e.message}")
    }.toString()

    /** `title` is only given for the song search. */
    fun askText(title: String, text: String): String? = ask { b, done ->
        val dp = resources.displayMetrics.density
        val edit = EditText(b.context).apply {
            setBackgroundResource(R.drawable.field)
            textSize = 20f
            if (title.isNotEmpty()) {
                setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.search, 0, 0, 0)
                compoundDrawablePadding = (12 * dp).toInt()
            }
            hint = title
            setText(text)
            setSelection(this.text.length)
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = (if (title.isEmpty()) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_SEARCH) or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setOnEditorActionListener { _, _, _ -> done(this.text.toString()); true }
        }
        val frame = FrameLayout(b.context).apply {
            val gap = (16 * dp).toInt()
            setPadding(gap, gap, gap, gap)
            addView(edit)
        }
        b.setView(frame) // no title: in landscape a phone keyboard leaves room for one line
            .apply {
                if (isTv(b.context)) { // a phone has the keyboard's own button and back
                    setPositiveButton(t("ตกลง", "OK")) { _, _ -> done(edit.text.toString()) }
                    setNegativeButton(t("ยกเลิก", "Cancel"), null)
                }
            }
            .create().apply {
                window!!.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
                window!!.setGravity(Gravity.TOP) // clear of the keyboard from the start
                show()
                window!!.setLayout(minOf(resources.displayMetrics.widthPixels, (720 * dp).toInt()), WindowManager.LayoutParams.WRAP_CONTENT)
            }
    }

    /** Folders to start from and their names: the shared storage and every USB drive or SD card, also one this app may not read yet. */
    private fun drives(): Map<File, String> {
        val drives = linkedMapOf(Environment.getExternalStorageDirectory() to t("ที่เก็บข้อมูลในเครื่อง", "Internal storage"))
        for (v in getSystemService(StorageManager::class.java).storageVolumes) {
            val id = v.uuid ?: continue
            if (v.isPrimary || v.state !in listOf(Environment.MEDIA_MOUNTED, Environment.MEDIA_MOUNTED_READ_ONLY)) continue
            // phones mount a USB drive only at the second path, which takes "all files access"
            val paths = listOf(File("/storage/$id"), File("/mnt/media_rw/$id"))
            drives[paths.find { it.canRead() } ?: paths[1]] = v.getDescription(this).takeUnless { it.isNullOrBlank() || it == id }
                ?: t("ไดรฟ์ภายนอก", "External drive") + " ($id)" // it has no name of its own
        }
        File("/storage").listFiles().orEmpty().filter { it.canRead() && it.name != "self" && it.name != "emulated" }
            .forEach { drives.putIfAbsent(it, it.name) }
        return drives
    }

    /** A drive that cannot be read: ask for "all files access", or say what else to do. */
    private fun askAllFiles() {
        val can = Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()
        val go = ask { b, done ->
            b.setMessage(when {
                can -> t("ต้องอนุญาตให้แอปเข้าถึงไฟล์ทั้งหมดก่อน จึงจะอ่านไดรฟ์นี้ได้ เมื่ออนุญาตแล้ว ให้ปิดแอปและเปิดใหม่",
                    "To read this drive, allow the app to access all files. Then close the app and open it again.")
                Build.VERSION.SDK_INT >= 30 -> t("ยังอ่านไดรฟ์นี้ไม่ได้ ให้ปิดแอปและเปิดใหม่", "This drive cannot be read yet. Close the app and open it again.")
                else -> t("Android รุ่นนี้ไม่ให้แอปอ่านไดรฟ์นี้ ให้คัดลอกไฟล์มาไว้ในเครื่อง", "This Android version does not let apps read this drive. Copy the files to this device.")
            })
            if (can) b.setPositiveButton(t("ไปที่การตั้งค่า", "Open settings")) { _, _ -> done("go") }
            b.setNegativeButton(if (can) t("ยกเลิก", "Cancel") else t("ปิด", "Close"), null).show()
        }
        if (go == null || Build.VERSION.SDK_INT < 30) return
        runOnUiThread {
            runCatching { startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))) }
                .recoverCatching { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                .onFailure { Toast.makeText(this, t("เครื่องนี้ไม่มีหน้าตั้งค่านี้", "This device has no such settings page"), Toast.LENGTH_LONG).show() }
        }
    }

    /**
     * Browse for `what`: "file", "files", "folder" or "save" (a folder to put `name` in).
     * The chosen paths, a line each. Paths and not content URIs: a song is several files side by side.
     */
    fun pickPath(what: String, title: String, exts: String, start: String, name: String): String? {
        val types = exts.split(",").filter { it.isNotEmpty() }
        var dir: File? = File(start).takeIf { start.isNotEmpty() && it.canRead() && it.isDirectory && !it.path.startsWith(filesDir.parent!!) }
        val picked = linkedSetOf<String>()
        while (true) {
            val here = dir
            val drives = drives()
            val inside = here?.listFiles().orEmpty().filter { !it.isHidden }.sortedBy { it.name.lowercase() }
            val dirs = if (here == null) drives.keys.toList() else inside.filter { it.isDirectory }
            val files = if (what == "file" || what == "files") inside.filter { it.isFile && it.extension.lowercase() in types } else emptyList()
            val rows = mutableListOf<Row>()
            if (here != null) {
                if (what == "folder") rows += Row(R.drawable.check, t("เลือกโฟลเดอร์นี้", "Choose this folder")) { here.path }
                if (what == "save") rows += Row(R.drawable.check, t("บันทึกที่นี่", "Save here") + ": $name") { File(here, name).path }
                if (drives.size > 1) rows += Row(R.drawable.drive, t("เปลี่ยนที่เก็บข้อมูล", "Change storage")) { dir = null; null }
                rows += Row(R.drawable.up, "..") { dir = if (here in drives) null else here.parentFile; null }
            }
            dirs.forEach { d ->
                rows += Row(if (here == null) R.drawable.drive else R.drawable.folder, if (here == null) drives.getValue(d) else d.name) {
                    if (here == null && !d.canRead()) askAllFiles() else dir = d
                    null
                }
            }
            files.forEach { f ->
                rows += Row(if (f.path in picked) R.drawable.box_on else if (what == "files") R.drawable.box else R.drawable.file, f.name) {
                    if (what == "file") f.path else { if (!picked.remove(f.path)) picked += f.path; null }
                }
            }
            val row = ask { b, done ->
                b.setTitle(here?.path ?: title.ifEmpty { t("เลือกที่เก็บข้อมูล", "Choose a drive") })
                    .setAdapter(rowsOf(b.context, rows)) { _, i -> done("$i") }
                    .setNegativeButton(t("ยกเลิก", "Cancel"), null)
                if (picked.isNotEmpty()) b.setPositiveButton(t("เพิ่ม ${picked.size} ไฟล์", "Add ${picked.size} files")) { _, _ -> done("done") }
                b.create().apply {
                    show()
                    listView.setSelection(scroll)
                }
            } ?: return null
            if (row == "done") return picked.joinToString("\n")
            scroll = if (files.isNotEmpty() && what == "files" && row.toInt() >= rows.size - files.size) row.toInt() else 0
            rows[row.toInt()].pick()?.let { return it }
        }
    }

    /** `pick` gives the answer, or null = go on browsing. */
    private class Row(val icon: Int, val label: String, val pick: () -> String?)

    private fun rowsOf(c: Context, rows: List<Row>) = object : ArrayAdapter<String>(c, android.R.layout.simple_list_item_1, rows.map { it.label }) {
        override fun getView(i: Int, old: View?, parent: ViewGroup) = super.getView(i, old, parent).also {
            (it as TextView).setCompoundDrawablesRelativeWithIntrinsicBounds(rows[i].icon, 0, 0, 0)
            it.compoundDrawablePadding = (16 * resources.displayMetrics.density).toInt()
        }
    }

    /** Row to come back to after ticking a file. */
    private var scroll = 0
}
