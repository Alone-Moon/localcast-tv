package ir.localcast.sender

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.io.File
import kotlin.math.abs

/** Receives videos and songs from the system share sheet and asks which folder gets them. */
class ShareActivity : AppCompatActivity() {
    companion object {
        /** Set by the main screen so its list reloads as soon as an import is saved. */
        var onImported: (() -> Unit)? = null

        private fun sharedDir(c: android.content.Context): File =
            File(c.getExternalFilesDir(null) ?: c.filesDir, "shared").apply { mkdirs() }

        /** Deletes our own copies that are no longer in the playlist. */
        fun prune(c: android.content.Context, items: List<MediaEntry>) {
            val used = items.map { it.uri }.toSet()
            sharedDir(c).listFiles()?.forEach {
                if (!it.name.endsWith(".part") && Uri.fromFile(it).toString() !in used) it.delete()
            }
        }
    }

    private var uris: List<Uri> = emptyList()

    private val permissions: Array<String>
        get() = if (Build.VERSION.SDK_INT >= 33)
            arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

    private fun allowed() = permissions.all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        uris = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        } else {
            listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        }
        // Only content from other apps; a file path could point at our own private files
        uris = uris.filter { it.scheme == "content" }
        if (uris.isEmpty()) {
            Toast.makeText(this, "فایلی برای افزودن پیدا نشد", Toast.LENGTH_SHORT).show()
            finish()
        } else if (uris.any { it.authority == MediaStore.AUTHORITY } && !allowed()) {
            // With this permission gallery files can be used in place instead of being copied
            ActivityCompat.requestPermissions(this, permissions, 1)
        } else {
            showPicker("")
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        showPicker("")
    }

    private fun label(dir: String) = if (dir.isEmpty()) "خانه" else "خانه / " + dir.replace("/", " / ")

    private fun showPicker(dir: String) {
        val children = PlaylistStore.loadFolders(this)
            .filter { it.isNotEmpty() && it.substringBeforeLast('/', "") == dir }
        val back = if (dir.isEmpty()) emptyList() else listOf("‹ بازگشت")
        val rows = back + children.map { "📁 " + it.substringAfterLast('/') }
        AlertDialog.Builder(this)
            .setTitle("افزودن ${uris.size} فایل به: ${label(dir)}")
            .setItems(rows.toTypedArray()) { _, which ->
                if (which < back.size) showPicker(dir.substringBeforeLast('/', ""))
                else showPicker(children[which - back.size])
            }
            .setPositiveButton("همین‌جا") { _, _ -> import(dir) }
            .setNeutralButton("＋ پوشه جدید") { _, _ -> askName(dir) }
            .setNegativeButton("انصراف") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun askName(parent: String) {
        val input = EditText(this).apply { setSingleLine() }
        AlertDialog.Builder(this)
            .setTitle("پوشه جدید در ${label(parent)}")
            .setView(input)
            .setPositiveButton("ساختن") { _, _ ->
                val name = input.text.toString().replace("/", "-").trim()
                if (name.isEmpty()) {
                    showPicker(parent)
                } else {
                    val path = if (parent.isEmpty()) name else "$parent/$name"
                    PlaylistStore.saveFolders(this, PlaylistStore.loadFolders(this) + path)
                    onImported?.invoke()
                    showPicker(path)
                }
            }
            .setNegativeButton("انصراف") { _, _ -> showPicker(parent) }
            .setOnCancelListener { showPicker(parent) }
            .show()
    }

    private fun nameAndSize(uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "media"
        var size = 0L
        try {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val s = c.getColumnIndex(OpenableColumns.SIZE)
                    if (n >= 0) name = c.getString(n) ?: name
                    if (s >= 0) size = c.getLong(s)
                }
            }
        } catch (_: Exception) {
        }
        return name.replace("/", "-") to size
    }

    /** True when the address will still be readable after the sharing app is gone. */
    private fun keepsAccess(uri: Uri): Boolean = try {
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        true
    } catch (_: Exception) {
        uri.authority == MediaStore.AUTHORITY && allowed()
    }

    private fun import(dir: String) {
        AlertDialog.Builder(this)
            .setMessage("در حال افزودن… برای فایل‌های بزرگ کمی طول می‌کشد.")
            .setCancelable(false)
            .show()
        val app = applicationContext
        Thread {
            val ready = mutableListOf<Pair<MediaEntry, File?>>()
            var failed = 0
            for (uri in uris) {
                var part: File? = null
                try {
                    val (name, size) = nameAndSize(uri)
                    val mime = contentResolver.getType(uri) ?: "video/*"
                    if (!mime.startsWith("video/") && !mime.startsWith("audio/")) { failed++; continue }
                    if (PlaylistStore.loadItems(app).any { it.folder == dir && it.title == name && it.sizeBytes == size }) continue
                    var target: File? = null
                    var address = uri.toString()
                    if (!keepsAccess(uri)) {
                        val file = File(sharedDir(app), "${System.nanoTime()}_${name.takeLast(80)}")
                        val temp = File(file.path + ".part")
                        part = temp
                        contentResolver.openInputStream(uri)!!.use { input ->
                            temp.outputStream().use { input.copyTo(it, 1 shl 16) }
                        }
                        target = file
                        address = Uri.fromFile(file).toString()
                    }
                    val id = "m_${abs((name + "_" + size + "_" + address).hashCode())}"
                    ready.add(MediaEntry(id, address, name, mime, size, mime.startsWith("audio/"), dir, null, null) to target)
                } catch (_: Exception) {
                    part?.delete()
                    failed++
                }
            }
            runOnUiThread {
                val items = PlaylistStore.loadItems(app)
                for ((entry, file) in ready) {
                    // Renamed only now, in the same step that lists it, so pruning cannot remove it
                    if (file != null && !File(file.path + ".part").renameTo(file)) { failed++; continue }
                    items.add(entry)
                }
                PlaylistStore.saveItems(app, items)
                onImported?.invoke()
                val message = if (failed > 0) "$failed فایل اضافه نشد (فضای گوشی را بررسی کنید)"
                else "به ${label(dir)} اضافه شد"
                Toast.makeText(app, message, Toast.LENGTH_LONG).show()
                if (!isFinishing) finish()
            }
        }.start()
    }
}
