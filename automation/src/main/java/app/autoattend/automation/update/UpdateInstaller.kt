package app.autoattend.automation.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 새 버전 APK 를 받아 시스템 설치 창을 띄운다. 설치는 사용자가 그 창에서 눌러야 됨 (몰래 설치하지 않음).
 * 서명이 다른 APK 는 안드로이드가 설치를 막는다.
 */
object UpdateInstaller {

    private const val TIMEOUT_MS = 15_000

    /** "이 앱에서 앱 설치" 허용 여부. 꺼져 있으면 permissionPage() 로 */
    fun allowed(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    fun permissionPage(context: Context) =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    /** 받아서 확인까지. 실패하면 예외. onProgress: 0~100 (백그라운드에서 부름) */
    suspend fun download(context: Context, onProgress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val apk = UpdateChecker.latestApk() ?: error("릴리스에 APK 가 없음")
        val dir = File(context.cacheDir, "update").apply { deleteRecursively(); mkdirs() }
        val file = File(dir, "update.apk")
        val sha = MessageDigest.getInstance("SHA-256")
        val c = URL(apk.url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = TIMEOUT_MS
            c.setRequestProperty("User-Agent", "AutoAttendance")
            if (c.responseCode != 200) error("HTTP ${c.responseCode}")
            val total = c.contentLengthLong
            var got = 0L
            var shown = -1
            c.inputStream.use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n); sha.update(buf, 0, n); got += n
                        val p = if (total > 0) (got * 100 / total).toInt() else 0
                        if (p != shown) { shown = p; onProgress(p) }
                    }
                }
            }
            if (total > 0 && got != total) error("덜 받음 ($got/$total)")
        } finally {
            c.disconnect()
        }
        val hex = sha.digest().joinToString("") { "%02x".format(it) }
        if (apk.sha256 != null && apk.sha256 != hex) error("받은 파일이 원본과 다름")
        val pkg = context.packageManager.getPackageArchiveInfo(file.path, 0)?.packageName
        if (pkg != context.packageName) error("우리 앱이 아님 ($pkg)")
        file
    }

    /** 시스템 설치 창 */
    fun installPage(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.update", file)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
