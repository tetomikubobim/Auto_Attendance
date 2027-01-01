package app.autoattend.automation

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import app.autoattend.core.scenario.RunControl
import kotlin.math.abs

/**
 * 실행 중 화면 오른쪽에 뜨는 작은 버튼 3개: ▶ 재생 / ⏸ 멈춤 / ↻ 리트라이.
 * 접근성 서비스 전용 창(TYPE_ACCESSIBILITY_OVERLAY)이라 "다른 앱 위에 표시" 권한이 필요 없다.
 * 끌어서 옮길 수 있음 (누를 곳을 가리면 옆으로 치우게). 화면을 찍을 땐 잠깐 숨긴다(OCR·캡처에 안 찍히게).
 */
internal class ControlOverlay(private val service: AccessibilityService, private val control: RunControl) {

    private val main = Handler(Looper.getMainLooper())
    private val wm = service.getSystemService(WindowManager::class.java)
    private var root: LinearLayout? = null
    private lateinit var play: TextView
    private lateinit var pause: TextView
    private lateinit var retry: TextView
    private var params: WindowManager.LayoutParams? = null

    fun show() = main.post {
        if (root != null) return@post
        val r = build()
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(6)
            y = (service.resources.displayMetrics.heightPixels * 0.42).toInt()
        }
        runCatching { wm.addView(r, lp) }.onSuccess {
            root = r; params = lp
            control.onChange = { main.post(::refresh) }
            refresh()
        }
    }

    fun hide() = main.post {
        control.onChange = null
        root?.let { runCatching { wm.removeView(it) } }
        root = null
    }

    /**
     * 실행하는 동안 화면이 저절로 안 꺼지게. 접근성으로 누르는 건 사용자 조작으로 안 쳐서, 화면 꺼짐 시간이
     * 짧은 폰(15·30초)은 도중에 꺼져 중단됨. 멈춰 둔 동안은 붙잡지 않음.
     */
    private fun keepScreenOn(on: Boolean) {
        val r = root ?: return
        val lp = params ?: return
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        val flags = if (on) lp.flags or flag else lp.flags and flag.inv()
        if (flags == lp.flags) return
        lp.flags = flags
        runCatching { wm.updateViewLayout(r, lp) }
    }

    /** 화면을 찍는 동안 안 보이게 (block 은 메인 스레드 밖에서 실행) */
    suspend fun <T> hiddenWhile(block: suspend () -> T): T {
        if (root == null) return block()
        setVisible(false)
        kotlinx.coroutines.delay(120)   // 다음 화면 그리기까지
        try {
            return block()
        } finally {
            setVisible(true)
        }
    }

    private fun setVisible(v: Boolean) = main.post { root?.visibility = if (v) View.VISIBLE else View.INVISIBLE }

    private fun refresh() {
        if (root == null) return
        val paused = control.paused
        keepScreenOn(!paused)
        play.setEnabledLook(paused)
        pause.setEnabledLook(!paused)
        retry.setEnabledLook(control.retryEnabled)
        (root?.background as? GradientDrawable)?.setColor(if (paused) 0xE6B26A00.toInt() else 0xCC202124.toInt())
    }

    private fun TextView.setEnabledLook(on: Boolean) {
        isEnabled = on
        alpha = if (on) 1f else 0.35f
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun build(): LinearLayout {
        val bar = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(6), dp(4), dp(6))
            background = GradientDrawable().apply { cornerRadius = dp(22).toFloat(); setColor(0xCC202124.toInt()) }
            elevation = dp(6).toFloat()
        }
        fun button(symbol: String, desc: String, onTap: () -> Unit) = TextView(service).apply {
            text = symbol
            contentDescription = desc
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            setOnClickListener { onTap() }
            bar.addView(this)
        }
        play = button("▶", "재생") { control.resume() }
        pause = button("⏸", "멈춤") { control.pause() }
        retry = button("↻", "리트라이 (처음부터 다시)") { control.requestRetry() }

        // 끌어서 옮기기: 버튼 위에서 시작해도 일정 거리 이상 움직이면 이동으로 처리
        val drag = object : View.OnTouchListener {
            var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moving = false
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                val lp = params ?: return false
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moving = false }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - downX; val dy = e.rawY - downY
                        if (!moving && (abs(dx) > dp(8) || abs(dy) > dp(8))) moving = true
                        if (moving) {
                            lp.x = (startX - dx).toInt()   // gravity END: x 는 오른쪽에서 잼
                            lp.y = (startY + dy).toInt()
                            root?.let { runCatching { wm.updateViewLayout(it, lp) } }
                            return true
                        }
                    }
                    MotionEvent.ACTION_UP -> if (moving) return true
                }
                return false
            }
        }
        listOf(play, pause, retry).forEach { it.setOnTouchListener(drag) }
        bar.setOnTouchListener(drag)
        return bar
    }

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), service.resources.displayMetrics,
    ).toInt()
}
