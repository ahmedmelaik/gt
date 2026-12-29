package com.gtin.search

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.provider.DocumentsContract
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import android.widget.FrameLayout
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebViewAssetLoader
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private lateinit var web: WebView
    private lateinit var root: FrameLayout
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    // اختيار ملف Excel لما تدوس "رفع ملف Excel جديد"
    private val pickFile = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        fileCallback?.onReceiveValue(if (uri != null) arrayOf(uri) else null)
        fileCallback = null
    }

    // حفظ ملف النسخة الاحتياطية في المكان اللي تختاره (التخزين، Drive...)
    private var pendingSave: String? = null
    private val saveDoc = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val txt = pendingSave
        pendingSave = null
        if (uri != null && txt != null) {
            try {
                contentResolver.openOutputStream(uri)?.use { it.write(txt.toByteArray(Charsets.UTF_8)) }
                Toast.makeText(this, "اتحفظت النسخة الاحتياطية", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "ما اتحفظتش: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    // حفظ ملف Excel
    private var pendingBin: ByteArray? = null
    private val saveXlsx = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri ->
        val b = pendingBin
        pendingBin = null
        if (uri != null && b != null) {
            try {
                contentResolver.openOutputStream(uri)?.use { it.write(b) }
                Toast.makeText(this, "اتحفظ ملف Excel", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "ما اتحفظش: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    // الصفحة بتنادي Android.copy(...) عشان تنسخ الـ GTIN
    inner class Bridge {
        @JavascriptInterface
        fun copy(text: String) {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("GTIN", text))
            runOnUiThread { Toast.makeText(this@MainActivity, "اتنسخ: $text", Toast.LENGTH_SHORT).show() }
        }

        // الصفحة بتبلّغ بالوضع (ليلي/نهاري) عشان نلوّن شريط الحالة والتنقل
        @JavascriptInterface
        fun theme(dark: Boolean) {
            runOnUiThread { applyTheme(dark) }
        }

        @JavascriptInterface
        fun themeColor(hex: String, lightBars: Boolean) {
            runOnUiThread {
                val bg = try { Color.parseColor(hex) } catch (e: Exception) { Color.parseColor("#141414") }
                web.setBackgroundColor(bg); root.setBackgroundColor(bg); window.decorView.setBackgroundColor(bg)
                WindowInsetsControllerCompat(window, window.decorView).apply {
                    isAppearanceLightStatusBars = lightBars
                    isAppearanceLightNavigationBars = lightBars
                }
            }
        }

        @JavascriptInterface
        fun saveFile(name: String, content: String) {
            runOnUiThread {
                pendingSave = content
                saveDoc.launch(name)
            }
        }

        // بيجيب صفحة تفاصيل دوا من موقع الهيئة ويرجّع خاناتها (label → value) للصفحة
        @JavascriptInterface
        fun fetchDetails(reqId: Int, url: String) {
            val u = Uri.parse(url)
            if (u.scheme != "https" || u.host != "www.sfda.gov.sa") return
            pool.execute {
                val json = try {
                    val c = (URL(url).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 20000; readTimeout = 30000
                        setRequestProperty("User-Agent", "Mozilla/5.0 (GtinSearch)")
                    }
                    val html = c.inputStream.bufferedReader().use { it.readText() }
                    c.disconnect()
                    parseDetails(html).toString()
                } catch (e: Exception) { "null" }
                runOnUiThread { web.evaluateJavascript("window.onFetched && window.onFetched($reqId,$json)", null) }
            }
        }

        // نص خام (للتحقق من وجود نسخة جديدة على GitHub)
        @JavascriptInterface
        fun fetchText(reqId: Int, url: String) {
            val host = Uri.parse(url).host
            if (!url.startsWith("https://") || host !in setOf("api.github.com", "www.sfda.gov.sa")) return
            pool.execute {
                val out = try {
                    val c = (URL(url).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 15000; readTimeout = 20000
                        setRequestProperty("User-Agent", "GtinSearch")
                    }
                    val t = c.inputStream.bufferedReader().use { it.readText() }
                    c.disconnect(); JSONObject.quote(t)
                } catch (e: Exception) { "null" }
                runOnUiThread { web.evaluateJavascript("window.onText && window.onText($reqId,$out)", null) }
            }
        }

        @JavascriptInterface
        fun versionCode(): Int = try {
            val pi = packageManager.getPackageInfo(packageName, 0)
            if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else @Suppress("DEPRECATION") pi.versionCode
        } catch (e: Exception) { 0 }

        // مشاركة صورة كارت الدوا (PNG base64)
        @JavascriptInterface
        fun shareImage(b64: String, name: String) {
            runOnUiThread {
                try {
                    val dir = java.io.File(cacheDir, "share").apply { mkdirs() }
                    val f = java.io.File(dir, (name.ifBlank { "drug" }).take(40) + ".png")
                    f.writeBytes(android.util.Base64.decode(b64, android.util.Base64.DEFAULT))
                    val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", f)
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "image/png"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(send, "مشاركة الدوا"))
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "ما قدرتش أشارك: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }

        // النسخ الاحتياطي التلقائي في فولدر يختاره المستخدم
        @JavascriptInterface
        fun pickBackupDir() { runOnUiThread { pickDir.launch(null) } }

        @JavascriptInterface
        fun backupDirName(): String {
            val u = prefs.getString("bkdir", null) ?: return ""
            return try {
                val tree = Uri.parse(u)
                val id = DocumentsContract.getTreeDocumentId(tree)
                id.substringAfter(':', id).ifBlank { "الفولدر" }
            } catch (e: Exception) { "" }
        }

        @JavascriptInterface
        fun autoBackup(name: String, content: String): Boolean {
            val u = prefs.getString("bkdir", null) ?: return false
            return try {
                val tree = Uri.parse(u)
                val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                val doc = DocumentsContract.createDocument(contentResolver, parent, "application/json", name) ?: return false
                contentResolver.openOutputStream(doc, "wt")?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                true
            } catch (e: Exception) { false }
        }

        @JavascriptInterface
        fun saveBinary(name: String, b64: String) {
            runOnUiThread {
                pendingBin = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                saveXlsx.launch(name)
            }
        }

        // ---- إشعارات الانتهاء ----
        @JavascriptInterface
        fun setExpiry(json: String) {
            prefs.edit().putString("expiry", json).apply()
            ExpiryWorker.runNow(this@MainActivity)
        }

        @JavascriptInterface
        fun notifState(): String {
            val allowed = Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            return JSONObject()
                .put("on", prefs.getBoolean("notifOn", false))
                .put("extra", prefs.getBoolean("notifExtra", true))
                .put("allowed", allowed && NotificationManagerCompat.from(this@MainActivity).areNotificationsEnabled())
                .toString()
        }

        @JavascriptInterface
        fun setNotif(on: Boolean, extra: Boolean) {
            prefs.edit().putBoolean("notifOn", on).putBoolean("notifExtra", extra).apply()
            runOnUiThread {
                if (on && Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) askNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
                else afterNotifChange()
            }
        }

        @JavascriptInterface
        fun scan() {
            runOnUiThread { invLoop = false; startScan() }
        }

        // ---- الجرد: مسح متتالي، الكاميرا بتفتح تاني لوحدها بعد كل علبة لحد ما تدوس رجوع ----
        @JavascriptInterface
        fun scanInv() {
            runOnUiThread {
                // نطلب إذن الإشعارات مرة قبل الجرد عشان إشعار الـ Expire يوصل
                if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("askedNotifInv", false) &&
                    ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    prefs.edit().putBoolean("askedNotifInv", true).apply()
                    askNotifInv.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else { invLoop = true; startScan() }
            }
        }

        // إشعار فوري أول ما تجرد علبة Expire
        @JavascriptInterface
        fun notifyExpire(title: String, text: String) {
            ExpiryWorker.notifyNow(this@MainActivity, title, text)
        }

        @JavascriptInterface
        fun stopInv() { invLoop = false }

        // رسالة وصوت فوق شاشة الكاميرا: ok = صوت عادي، warn = صنف منتهي أو قرّب، dup = علبة اتمسحت قبل كده
        @JavascriptInterface
        fun say(msg: String, kind: String) {
            runOnUiThread {
                Toast.makeText(this@MainActivity, msg, if (kind == "ok") Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
                try {
                    when (kind) {
                        "warn" -> tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 450)
                        "dup" -> tone.startTone(ToneGenerator.TONE_PROP_NACK, 250)
                        "near" -> tone.startTone(ToneGenerator.TONE_PROP_ACK, 220)
                        else -> tone.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
                    }
                    if (kind == "warn") vibrate(400)
                } catch (_: Exception) {}
            }
        }
    }

    private fun applyTheme(dark: Boolean) {
        val bg = if (dark) Color.parseColor("#141414") else Color.parseColor("#F5F3FF")
        web.setBackgroundColor(bg)
        root.setBackgroundColor(bg)
        window.decorView.setBackgroundColor(bg)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }

    private val pool = Executors.newFixedThreadPool(4)
    private val askNotif = registerForActivityResult(ActivityResultContracts.RequestPermission()) { afterNotifChange() }
    private fun afterNotifChange() {
        if (prefs.getBoolean("notifOn", false)) { ExpiryWorker.schedule(this); ExpiryWorker.runNow(this) }
        web.evaluateJavascript("window.onNotifState && window.onNotifState()", null)
    }
    private var pageReady = false
    private var pendingOpen: String? = null
    private fun handleOpen(i: Intent?) {
        if (i == null) return
        val o = i.getStringExtra("open") ?: return
        i.removeExtra("open")
        if (pageReady) web.evaluateJavascript("window.openHist && window.openHist()", null) else pendingOpen = o
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOpen(intent)
    }
    private val prefs by lazy { getSharedPreferences("gtin", MODE_PRIVATE) }
    private val pickDir = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
                prefs.edit().putString("bkdir", uri.toString()).apply()
                web.evaluateJavascript("window.onBackupDir && window.onBackupDir()", null)
            } catch (e: Exception) {
                Toast.makeText(this, "ما قدرتش آخد صلاحية الفولدر", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun parseDetails(html: String): JSONObject {
        val out = JSONObject()
        val row = Regex("<tr[^>]*>(.*?)</tr>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val cell = Regex("<t[hd][^>]*>(.*?)</t[hd]>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        for (m in row.findAll(html)) {
            val cells = cell.findAll(m.groupValues[1]).map {
                android.text.Html.fromHtml(it.groupValues[1], android.text.Html.FROM_HTML_MODE_LEGACY)
                    .toString().replace(Regex("\\s+"), " ").trim()
            }.filter { it.isNotEmpty() }.toList()
            if (cells.size >= 2) out.put(cells[0].trimEnd(':').trim(), cells[1])
        }
        return out
    }

    private var invLoop = false
    private val askNotifInv = registerForActivityResult(ActivityResultContracts.RequestPermission()) { invLoop = true; startScan() }
    private val tone by lazy { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90) }
    private fun vibrate(ms: Long) {
        try {
            val v = if (Build.VERSION.SDK_INT >= 31) (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            else @Suppress("DEPRECATION") (getSystemService(VIBRATOR_SERVICE) as Vibrator)
            v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {}
    }

    private fun startScan() {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_DATA_MATRIX, Barcode.FORMAT_EAN_13, Barcode.FORMAT_QR_CODE)
            .enableAutoZoom()
            .build()
        GmsBarcodeScanning.getClient(this, options).startScan()
            .addOnSuccessListener { code ->
                val raw = code.rawValue ?: ""
                val r = Gs1.parse(raw)
                val json = JSONObject()
                    .put("raw", raw)
                    .put("gtin", r["01"] ?: "")
                    .put("exp", r["17"] ?: "")
                    .put("bn", r["10"] ?: "")
                    .put("sn", r["21"] ?: "")
                if (invLoop) {
                    web.evaluateJavascript("window.onInvScan && window.onInvScan($json)", null)
                    web.postDelayed({ if (invLoop) startScan() }, 900)
                } else {
                    web.evaluateJavascript("window.onScan && window.onScan($json)", null)
                }
            }
            .addOnCanceledListener {
                if (invLoop) { invLoop = false; web.evaluateJavascript("window.onInvDone && window.onInvDone()", null) }
            }
            .addOnFailureListener { e ->
                if (invLoop) { invLoop = false; web.evaluateJavascript("window.onInvDone && window.onInvDone()", null) }
                Toast.makeText(this, "المسح ما اشتغلش: ${e.message}", Toast.LENGTH_LONG).show()
            }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        web = WebView(this)
        web.setBackgroundColor(Color.parseColor("#141414"))
        // الـ WebView بيتجاهل الـ padding بتاعه، فبنحطه جوه FrameLayout ونعمل الـ padding للحاوية
        root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#141414"))
            addView(web, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        setContentView(root)

        // عشان الصفحة تبدأ تحت شريط الحالة وفوق شريط التنقل والكيبورد
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }

        // بيخدم ملفات assets على https://appassets.androidplatform.net عشان localStorage يشتغل صح
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            setSupportMultipleWindows(false)
            allowFileAccess = false
            allowContentAccess = true
        }
        web.addJavascriptInterface(Bridge(), "Android")

        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                pageReady = true
                if (pendingOpen != null) {
                    pendingOpen = null
                    view.postDelayed({ view.evaluateJavascript("window.openHist && window.openHist()", null) }, 2200)
                }
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url)

            // أي رابط خارجي (الهيئة، Drugs.com، DailyMed) يفتح في المتصفح
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                if (url.host == "appassets.androidplatform.net") return false
                try { startActivity(Intent(Intent.ACTION_VIEW, url)) } catch (_: Exception) {}
                return true
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                pickFile.launch("*/*")
                return true
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // لو نافذة الـ QR مفتوحة اقفلها، غير كده اخرج
                web.evaluateJavascript(
                    "(function(){var d=document.getElementById('dlg');if(d&&d.open){d.close();return 1}return 0})()"
                ) { r -> if (r != "1") finish() }
            }
        })

        if (prefs.getBoolean("notifOn", false)) ExpiryWorker.schedule(this)
        handleOpen(intent)

        if (savedInstanceState == null) {
            web.loadUrl("https://appassets.androidplatform.net/assets/index.html")
        } else {
            // بعد تدوير الشاشة ما نعيدش شاشة البداية
            web.loadUrl("https://appassets.androidplatform.net/assets/index.html#nosplash")
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }
}
