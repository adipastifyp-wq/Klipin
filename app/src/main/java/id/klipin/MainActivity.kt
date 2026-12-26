package id.klipin

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private var server = ""
    private var token = ""
    private var index = 0
    private var posts = JSONArray()

    override fun onCreate(state: Bundle?) { super.onCreate(state); login() }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; fitsSystemWindows = true; setPadding(32, 32, 32, 32)
    }
    private fun LinearLayout.input(h: String) = EditText(context).also { it.hint = h; addView(it) }
    private fun LinearLayout.button(t: String, run: () -> Unit) =
        Button(context).also { it.text = t; it.setOnClickListener { run() }; addView(it) }

    private fun call(path: String, form: String? = null, file: Uri? = null, done: (String) -> Unit) = thread {
        try {
            val c = URL(server + path).openConnection() as HttpURLConnection
            c.setRequestProperty("Authorization", token)
            c.connectTimeout = 90000
            if (form != null) { c.doOutput = true; c.outputStream.use { it.write(form.toByteArray()) } }
            if (file != null) {
                c.requestMethod = "POST"; c.doOutput = true; c.setChunkedStreamingMode(0)
                c.setRequestProperty("Content-Type", "video/mp4")
                contentResolver.openInputStream(file)!!.use { i -> c.outputStream.use { i.copyTo(it) } }
            }
            val ok = c.responseCode < 300
            val text = (if (ok) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
            runOnUiThread { if (ok) done(text) else toast(text) }
        } catch (e: Exception) { runOnUiThread { toast("Gagal terhubung: ${e.message}") } }
    }

    private fun login() {
        val v = column()
        val prefs = getPreferences(MODE_PRIVATE)
        val s = v.input("Alamat server (https://...)").apply { setText(prefs.getString("server", "")) }
        val u = v.input("Nama pengguna")
        val p = v.input("Password (min. 8)").apply { inputType = 129 }
        fun go(path: String) {
            server = s.text.toString().trim().trimEnd('/')
            prefs.edit().putString("server", server).apply()
            call(path, "user=${enc(u.text.toString())}&pass=${enc(p.text.toString())}") { token = it; load() }
        }
        v.button("Masuk") { go("/login") }
        v.button("Daftar") { go("/register") }
        setContentView(v)
    }

    private fun load() = call("/feed") {
        posts = if (it.trim() == "null") JSONArray() else JSONArray(it)
        show()
    }

    private fun show() {
        val v = column()
        v.button("Upload video") {
            startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("video/mp4"), 1)
        }
        v.button("Muat ulang") { load() }
        if (posts.length() == 0) { setContentView(v); return }
        index = index.coerceIn(0, posts.length() - 1)
        val p: JSONObject = posts.getJSONObject(posts.length() - 1 - index)
        val id = p.getString("ID")
        v.addView(TextView(this).apply { text = "@${p.getString("User")}\n${p.getString("Caption")}"; textSize = 18f })
        val video = VideoView(this)
        video.setVideoURI(Uri.parse("$server/v/$id"))
        video.setOnPreparedListener { it.isLooping = true; video.start() }
        val box = FrameLayout(this)
        box.addView(video, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        v.addView(box, LinearLayout.LayoutParams(-1, 0, 1f))
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER }
        bar.button("◀") { index--; show() }
        bar.button("♥ ${p.getJSONObject("Likes").length()}") { call("/like", "id=$id") { load() } }
        bar.button("Komentar") { comments(p) }
        bar.button("▶") { index++; show() }
        v.addView(bar as View)
        setContentView(v)
    }

    private fun comments(p: JSONObject) {
        val list = p.optJSONArray("Comments") ?: JSONArray()
        val v = column()
        for (i in 0 until list.length()) v.addView(TextView(this).apply { text = list.getString(i) })
        val input = v.input("Tulis komentar")
        AlertDialog.Builder(this).setView(ScrollView(this).apply { addView(v) })
            .setPositiveButton("Kirim") { _, _ ->
                call("/comment", "id=${p.getString("ID")}&text=${enc(input.text.toString())}") { load() }
            }.setNegativeButton("Tutup", null).show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val uri = data?.data ?: return
        val caption = EditText(this).apply { hint = "Deskripsi" }
        AlertDialog.Builder(this).setView(caption).setPositiveButton("Posting") { _, _ ->
            toast("Mengunggah...")
            call("/upload?caption=${enc(caption.text.toString())}", file = uri) { index = 0; load() }
        }.show()
    }
}
