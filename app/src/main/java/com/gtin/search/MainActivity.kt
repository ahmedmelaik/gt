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
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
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

        @JavascriptInterface
        fun scan() {
            runOnUiThread { startScan() }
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
                web.evaluateJavascript("window.onScan && window.onScan($json)", null)
            }
            .addOnFailureListener { e ->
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
