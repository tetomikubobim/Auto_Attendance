package app.autoattend.automation.trigger

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** 출석체크 관련 알림. "대기 중"·"멈춤" 알림은 누르면(잠금을 풀고 앱이 열리면) 실행한다. 저절로 실행하지 않음 */
object CheckInNotifier {

    private const val CHANNEL = "pending"
    private const val ID_PENDING = 1
    private const val ID_SERVICE_OFF = 2
    private const val ID_FAILED = 3
    private const val ID_EXCHANGE = 4
    private const val ID_BOARD_FULL = 5
    private const val ID_UPDATE = 6

    /** 앱 화면을 열 때 붙는 표시. 화면 쪽에서 받으면 바로 실행 요청 */
    const val EXTRA_RUN_PENDING = "app.autoattend.extra.RUN_PENDING"

    fun showPending(context: Context) = show(
        context, ID_PENDING,
        "출석체크 대기 중",
        "눌러서 출석체크를 시작하세요",
    )

    /** 실행 중 사용자가 끼어들어(화면 꺼짐·다른 앱) 멈춤. 대기 중 알림과 같은 자리를 씀 */
    fun showInterrupted(context: Context) = show(
        context, ID_PENDING,
        "출석체크를 멈췄어요",
        "눌러서 이어서 하기",
    )

    fun showServiceOff(context: Context) = show(
        context, ID_SERVICE_OFF,
        "출석체크를 못 했어요",
        "접근성 서비스가 꺼져 있어요. 눌러서 켜 주세요",
    )

    /**
     * 재시도까지 실패. 토스트는 놓치기 쉬워서 남는 알림으로.
     * uiChanged: 같은 단계에서 여러 날 실패 → 스토어 화면이 바뀌었을 가능성
     */
    fun showFailed(context: Context, uiChanged: Boolean, lines: List<String>) = show(
        context, ID_FAILED,
        if (uiChanged) "스토어 화면이 바뀐 것 같아요" else "출석체크 실패",
        lines.joinToString("\n"),
        runPending = false,
    )

    /** 보상 교환 결과 (받은 보상 / 교환 안 한 이유). 눌러도 실행하지 않고 앱만 열림 */
    fun showExchange(context: Context, title: String, text: String) =
        show(context, ID_EXCHANGE, title, text, runPending = false)

    /** 이번 달 출석판을 다 채움. 눌러도 실행하지 않고 앱만 열림 */
    fun showBoardFull(context: Context, title: String, text: String) =
        show(context, ID_BOARD_FULL, title, text, runPending = false)

    /** 새 버전 나옴. 누르면 view(내려받기 페이지)가 열림. 알림 권한이 없어 못 띄웠으면 false */
    fun showUpdate(context: Context, version: String, view: Intent): Boolean =
        show(context, ID_UPDATE, "새 버전이 나왔어요 ($version)", "눌러서 내려받기", runPending = false, open = view)

    fun cancelPending(context: Context) = NotificationManagerCompat.from(context).cancel(ID_PENDING)
    fun cancelFailed(context: Context) = NotificationManagerCompat.from(context).cancel(ID_FAILED)

    private fun show(
        context: Context, id: Int, title: String, text: String, runPending: Boolean = true,
        /** 누르면 열 화면. 없으면 우리 앱 */
        open: Intent? = null,
    ): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        ensureChannel(context)
        val target = open ?: context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.also { if (runPending) it.putExtra(EXTRA_RUN_PENDING, true) }
        val pi = target?.let {
            PendingIntent.getActivity(context, id, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_today)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))   // 여러 줄 펼쳐 보기
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        NotificationManagerCompat.from(context).notify(id, n)
        return true
    }

    private fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "출석체크 알림", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
    }
}
