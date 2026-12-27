package app.autoattend.automation

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import android.view.Display
import androidx.annotation.RequiresApi
import app.autoattend.core.ui.Box
import app.autoattend.core.ui.ScreenText
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume

/**
 * 화면을 찍어(접근성 takeScreenshot, Android 11+) 기기 안에서 글자를 읽는다 (ML Kit 한국어, 인터넷 안 씀).
 * 글자 없는 그림 버튼(갤럭시 출석 보상판)을 확인할 때만 쓴다. 안 되면 null → 호출 쪽이 "확인 못 함"으로 처리.
 */
internal object ScreenReader {

    private const val TAG = "AutoAttend"

    suspend fun read(service: AccessibilityService, saveAs: String?): List<ScreenText>? {
        if (Build.VERSION.SDK_INT < 30) return null
        val bmp = capture(service) ?: return null
        return try {
            saveAs?.let { name -> runCatching { save(service, bmp, name) }.onFailure { Log.w(TAG, "화면 저장 실패", it) } }
            recognize(bmp)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "글자 인식 실패", e)
            null
        } finally {
            bmp.recycle()
        }
    }

    /** 화면을 찍어 file 로 저장만 (글자 인식 없음). 찍기 간격 제한에 걸리면 한 번 더 */
    suspend fun saveShot(service: AccessibilityService, file: File): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        var bmp = capture(service)
        if (bmp == null) { kotlinx.coroutines.delay(1_100); bmp = capture(service) }
        bmp ?: return false
        return try {
            file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            true
        } catch (e: Exception) {
            Log.w(TAG, "화면 저장 실패", e); false
        } finally {
            bmp.recycle()
        }
    }

    @RequiresApi(30)
    private suspend fun capture(service: AccessibilityService): Bitmap? = suspendCancellableCoroutine { cont ->
        service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor,
            object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    val hw = result.hardwareBuffer
                    val bmp = Bitmap.wrapHardwareBuffer(hw, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                    hw.close()
                    if (cont.isActive) cont.resume(bmp)
                }

                override fun onFailure(errorCode: Int) {
                    Log.w(TAG, "화면 찍기 실패 ($errorCode)")
                    if (cont.isActive) cont.resume(null)
                }
            })
    }

    private suspend fun recognize(bmp: Bitmap): List<ScreenText>? = suspendCancellableCoroutine { cont ->
        val client = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        client.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { text ->
                val lines = text.textBlocks.flatMap { it.lines }.mapNotNull { line ->
                    val r = line.boundingBox ?: return@mapNotNull null
                    ScreenText(line.text, Box(r.left, r.top, r.right, r.bottom))
                }
                if (cont.isActive) cont.resume(lines)
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "글자 인식 실패", e)
                if (cont.isActive) cont.resume(null)
            }
            .addOnCompleteListener { client.close() }
    }

    private fun save(service: AccessibilityService, bmp: Bitmap, name: String) {
        val dir = service.getExternalFilesDir("dumps") ?: service.filesDir
        File(dir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
