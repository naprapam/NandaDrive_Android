package com.nandadrive.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Message
import android.view.View
import android.webkit.*
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.text.DateFormat
import java.util.Date

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val results = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        filePathCallback?.onReceiveValue(results)
        filePathCallback = null
    }

    private val folderBackupPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            try {
                contentResolver.takePersistableUriPermission(uri, takeFlags)
            } catch (_: SecurityException) {
                // Abaikan jika provider tidak mendukung persistable permission
            }
            BackupPrefs.addFolderUri(this, uri)
            Toast.makeText(this, "Folder backup ditambahkan", Toast.LENGTH_SHORT).show()
            if (BackupPrefs.isBackupEnabled(this)) {
                AutoBackupWorker.schedule(this)
            }
        }
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* optional */ }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        webView = findViewById(R.id.webView)
        progressBar = findViewById(R.id.progressBar)

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            useWideViewPort = true
            loadWithOverviewMode = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            userAgentString = userAgentString.replace("; wv", "")
        }

        webView.addJavascriptInterface(AndroidBridge(), "NandaAndroid")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                if (isInternalWebAppUrl(url)) return false
                openExternalUrl(url)
                return true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                injectTokenSyncScript(view)
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progressBar.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
                progressBar.progress = newProgress
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = filePathCallback
                return try {
                    val intent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                    fileChooserLauncher.launch(intent)
                    true
                } catch (e: Exception) {
                    this@MainActivity.filePathCallback = null
                    false
                }
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                val tempWebView = WebView(this@MainActivity)
                tempWebView.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                        val target = req?.url?.toString()
                        if (!target.isNullOrBlank()) openExternalUrl(target)
                        return true
                    }
                }
                transport.webView = tempWebView
                resultMsg.sendToTarget()
                return true
            }
        }

        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                Toast.makeText(this, "Memproses unduhan…", Toast.LENGTH_SHORT).show()
                return@setDownloadListener
            }
            try {
                val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
                val request = DownloadManager.Request(Uri.parse(url)).apply {
                    setMimeType(mimeType)
                    addRequestHeader("User-Agent", userAgent)
                    setDescription("Mengunduh file dari Nanda Drive")
                    setTitle(fileName)
                    setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                }
                val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
                dm.enqueue(request)
                Toast.makeText(this, "Unduhan dimulai", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                openExternalUrl(url)
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    syncTokenFromWebView {
                        showNativeQuickMenu()
                    }
                }
            }
        })

        webView.loadUrl(BackupPrefs.getWebUrl(this))
    }

    private fun injectTokenSyncScript(view: WebView?) {
        val js = """
            (function() {
              try {
                function grabToken() {
                  var keys = ['nd_token', 'cp_token', 'token', 'session_token', 'auth_token'];
                  for (var i = 0; i < keys.length; i++) {
                    var v = sessionStorage.getItem(keys[i]) || localStorage.getItem(keys[i]);
                    if (v && v !== 'null' && v !== 'undefined' && v.trim() !== '') {
                      if (window.NandaAndroid && window.NandaAndroid.syncToken) {
                        window.NandaAndroid.syncToken(v.trim());
                      }
                      return v.trim();
                    }
                  }
                  if (typeof STATE !== 'undefined' && STATE && STATE.token) {
                    if (window.NandaAndroid && window.NandaAndroid.syncToken) {
                      window.NandaAndroid.syncToken(String(STATE.token).trim());
                    }
                    return String(STATE.token).trim();
                  }
                  return '';
                }
                grabToken();
                if (!window.__ndTokenWatcherInstalled) {
                  window.__ndTokenWatcherInstalled = true;
                  var origSetItem = Storage.prototype.setItem;
                  Storage.prototype.setItem = function(k, v) {
                    origSetItem.apply(this, arguments);
                    if (k === 'nd_token' || k === 'cp_token' || k === 'token') {
                      if (v && window.NandaAndroid && window.NandaAndroid.syncToken) {
                        window.NandaAndroid.syncToken(String(v).trim());
                      }
                    }
                  };
                  setInterval(grabToken, 3000);
                }
              } catch (e) {}
            })();
        """.trimIndent()
        view?.evaluateJavascript(js, null)
    }

    private fun syncTokenFromWebView(onComplete: () -> Unit) {
        if (!::webView.isInitialized) {
            onComplete()
            return
        }
        val js = """
            (function() {
              try {
                var keys = ['nd_token', 'cp_token', 'token', 'session_token', 'auth_token'];
                for (var i = 0; i < keys.length; i++) {
                  var v = sessionStorage.getItem(keys[i]) || localStorage.getItem(keys[i]);
                  if (v && v !== 'null' && v !== 'undefined' && v.trim() !== '') return v.trim();
                }
                if (typeof STATE !== 'undefined' && STATE && STATE.token) return String(STATE.token).trim();
              } catch (e) {}
              return '';
            })();
        """.trimIndent()
        webView.evaluateJavascript(js) { raw ->
            val token = raw?.trim('"')?.takeIf { it.isNotBlank() && it != "null" } ?: ""
            if (token.isNotEmpty()) {
                BackupPrefs.saveSessionToken(this, token)
            }
            onComplete()
        }
    }

    private fun isInternalWebAppUrl(url: String): Boolean {
        val u = url.lowercase()
        val configured = BackupPrefs.getWebUrl(this).lowercase()
        return u.startsWith("https://script.google.com/") ||
            u.startsWith("https://script.googleusercontent.com/") ||
            u.startsWith("https://accounts.google.com/") ||
            (configured.isNotBlank() && u.startsWith(configured))
    }

    private fun openExternalUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            Toast.makeText(this, "Tidak ada aplikasi untuk membuka tautan", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showNativeQuickMenu() {
        val enabled = BackupPrefs.isBackupEnabled(this)
        val folderCount = BackupPrefs.getFolderUris(this).size
        val hasToken = BackupPrefs.getSessionToken(this).isNotBlank()
        val options = arrayOf(
            if (enabled) "Matikan Backup Otomatis (Aktif • $folderCount folder)" else "Aktifkan Backup Otomatis ($folderCount folder)",
            "Tambah Folder Backup Perangkat",
            "Jalankan Backup Sekarang",
            "Status Backup Terakhir (${if (hasToken) "Login OK" else "Belum Login"})",
            "Hapus Daftar Folder Backup",
            "Ubah URL Web App",
            "Keluar Aplikasi"
        )
        AlertDialog.Builder(this)
            .setTitle("Nanda Drive — Pengaturan Perangkat")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        val next = !enabled
                        BackupPrefs.setBackupEnabled(this, next)
                        if (next) AutoBackupWorker.schedule(this) else AutoBackupWorker.cancel(this)
                        Toast.makeText(this, if (next) "Backup otomatis aktif" else "Backup otomatis dimatikan", Toast.LENGTH_SHORT).show()
                    }
                    1 -> folderBackupPickerLauncher.launch(null)
                    2 -> {
                        syncTokenFromWebView {
                            AutoBackupWorker.runNow(this)
                            Toast.makeText(this, "Memulai backup di latar belakang…", Toast.LENGTH_SHORT).show()
                        }
                    }
                    3 -> showLastBackupStatusDialog()
                    4 -> {
                        BackupPrefs.clearAllFolders(this)
                        Toast.makeText(this, "Daftar folder backup dikosongkan", Toast.LENGTH_SHORT).show()
                    }
                    5 -> promptChangeUrl()
                    6 -> finish()
                }
            }
            .show()
    }

    private fun showLastBackupStatusDialog() {
        val lastTime = BackupPrefs.getLastTime(this).let {
            if (it <= 0L) "-" else DateFormat.getDateTimeInstance().format(Date(it))
        }
        val status = BackupPrefs.getLastStatus(this)
        val hasToken = BackupPrefs.getSessionToken(this).isNotBlank()
        val folders = BackupPrefs.getFolderUris(this)

        val msg = buildString {
            appendLine("Token Login: ${if (hasToken) "Tersimpan" else "Belum tersimpan (login di halaman utama)"}")
            appendLine("Jumlah Folder Terpilih: ${folders.size}")
            appendLine("Waktu Terakhir: $lastTime")
            appendLine()
            appendLine("Hasil / Catatan:")
            appendLine(status)
        }
        AlertDialog.Builder(this)
            .setTitle("Status Backup Terakhir")
            .setMessage(msg)
            .setPositiveButton("Tutup", null)
            .show()
    }

    private fun promptChangeUrl() {
        val input = android.widget.EditText(this).apply {
            setText(BackupPrefs.getWebUrl(this@MainActivity))
        }
        AlertDialog.Builder(this)
            .setTitle("URL Web App (/exec)")
            .setView(input)
            .setPositiveButton("Simpan & Muat") { _, _ ->
                val url = input.text.toString().trim()
                if (url.startsWith("https://")) {
                    BackupPrefs.setWebUrl(this, url)
                    webView.loadUrl(url)
                } else {
                    Toast.makeText(this, "URL harus diawali https://", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    inner class AndroidBridge {
        @JavascriptInterface
        fun openNativeBackupMenu() {
            runOnUiThread {
                syncTokenFromWebView { showNativeQuickMenu() }
            }
        }

        @JavascriptInterface
        fun pickBackupFolder() {
            runOnUiThread { folderBackupPickerLauncher.launch(null) }
        }

        @JavascriptInterface
        fun getBackupFoldersJson(): String {
            return BackupPrefs.getFolderSummaryJson(this@MainActivity)
        }

        @JavascriptInterface
        fun syncToken(token: String) {
            BackupPrefs.saveSessionToken(this@MainActivity, token)
        }
    }
}
