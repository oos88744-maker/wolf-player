package com.wolf.player

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

class LoginActivity : AppCompatActivity() {
    private lateinit var store: Store
    private lateinit var host: EditText
    private lateinit var user: EditText
    private lateinit var pass: EditText
    private lateinit var err: TextView
    private lateinit var progress: ProgressBar
    private lateinit var loginBtn: Button
    private var filling = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        if (store.account != null) {
            openMain(); return
        }
        setContentView(R.layout.activity_login)
        host = findViewById(R.id.host)
        user = findViewById(R.id.user)
        pass = findViewById(R.id.pass)
        err = findViewById(R.id.err)
        progress = findViewById(R.id.progress)
        loginBtn = findViewById(R.id.login)

        // إذا لصقت رابط M3U في خانة الهوست يتفكك تلقائياً
        host.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (filling) return
                Xtream.fromLink(s?.toString() ?: "")?.let { fill(it) }
            }
        })

        findViewById<Button>(R.id.paste).setOnClickListener { pasteLink() }
        loginBtn.setOnClickListener { doLogin() }
        findViewById<Button>(R.id.saved).setOnClickListener { showSaved() }
        findViewById<Button>(R.id.net).setOnClickListener { showNetSettings(this) }
    }

    private fun fill(a: Account) {
        filling = true
        host.setText(a.host)
        user.setText(a.user)
        pass.setText(a.pass)
        filling = false
        err.text = "✔ تم سحب بيانات الاشتراك من الرابط"
        err.setTextColor(getColor(R.color.acc))
    }

    private fun pasteLink() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
        if (text.isNullOrEmpty()) {
            Toast.makeText(this, "الحافظة فاضية — انسخ رابط الاشتراك أول", Toast.LENGTH_SHORT).show(); return
        }
        val a = Xtream.fromLink(text)
        if (a != null) {
            fill(a); doLogin()
        } else if (M3u.looksLikePlaylist(text)) {
            filling = true; host.setText(text); user.setText(""); pass.setText(""); filling = false
            doLogin()
        } else {
            filling = true; host.setText(text); filling = false
            Toast.makeText(this, "تم لصق الهوست — اكتب اليوزر والباسورد", Toast.LENGTH_SHORT).show()
        }
    }

    private fun doLogin() {
        val raw = host.text.toString().trim()
        val u0 = user.text.toString().trim()
        val p0 = pass.text.toString().trim()
        // رابط قائمة M3U عادي بدون يوزر وباسورد (مثل iptv-org)
        val a = if (u0.isEmpty() && p0.isEmpty() && M3u.looksLikePlaylist(raw))
            Account(M3u.normUrl(raw), "", "", "m3u")
        else Account(Xtream.normHost(raw), u0, p0)
        if (!a.isM3u && (a.host.isEmpty() || a.user.isEmpty() || a.pass.isEmpty())) {
            showErr("عبّ كل الخانات أو الصق رابط M3U"); return
        }
        progress.visibility = View.VISIBLE
        loginBtn.isEnabled = false
        err.text = if (a.isM3u) "جاري تحميل القائمة... (القوائم الكبيرة تاخذ ثواني)" else "جاري التحقق من الاشتراك..."
        err.setTextColor(getColor(R.color.mut))
        Thread {
            val r = runCatching { Xtream.login(a) }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                progress.visibility = View.GONE
                loginBtn.isEnabled = true
                r.onSuccess { info ->
                    store.account = a
                    store.addSaved(a)
                    Toast.makeText(this, info.text(), Toast.LENGTH_LONG).show()
                    openMain()
                }.onFailure { showErr("فشل الدخول: ${it.message}") }
            }
        }.start()
    }

    private fun showErr(m: String) {
        err.text = m
        err.setTextColor(0xFFFF6B6B.toInt())
    }

    private fun showSaved() {
        val list = store.savedAccounts()
        if (list.isEmpty()) {
            Toast.makeText(this, "ما فيه حسابات محفوظة", Toast.LENGTH_SHORT).show(); return
        }
        AlertDialog.Builder(this)
            .setTitle("الحسابات المحفوظة")
            .setItems(list.map { if (it.isM3u) "M3U  •  ${it.host}" else "${it.user}  •  ${it.host}" }.toTypedArray()) { _, i -> fill(list[i]); doLogin() }
            .show()
    }

    private fun openMain() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
