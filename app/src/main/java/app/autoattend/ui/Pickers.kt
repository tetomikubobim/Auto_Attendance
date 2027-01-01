package app.autoattend.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.autoattend.core.data.AppSettings
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

private val WHEEL_ITEM = 44.dp
private const val WHEEL_VISIBLE = 5
private const val WHEEL_LOOPS = 1000

/** 끝없이 도는 스크롤 휠. value 가 밖에서 바뀌면 그 값으로 굴러감 */
@Composable
private fun Wheel(count: Int, value: Int, label: (Int) -> String, onChange: (Int) -> Unit, modifier: Modifier = Modifier) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = count * (WHEEL_LOOPS / 2) + value)
    val itemPx = with(LocalDensity.current) { WHEEL_ITEM.toPx() }
    val center by remember {
        derivedStateOf { state.firstVisibleItemIndex + if (state.firstVisibleItemScrollOffset > itemPx / 2) 1 else 0 }
    }
    LaunchedEffect(Unit) { snapshotFlow { center % count }.collect(onChange) }
    LaunchedEffect(value) {
        if (center % count == value) return@LaunchedEffect
        val base = center - center % count
        val target = listOf(base + value - count, base + value, base + value + count).minBy { abs(it - center) }
        state.animateScrollToItem(target)
    }
    Box(modifier.height(WHEEL_ITEM * WHEEL_VISIBLE), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxWidth().height(WHEEL_ITEM)
                .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(12.dp))
        )
        LazyColumn(
            state = state,
            flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Center),
            contentPadding = PaddingValues(vertical = WHEEL_ITEM * (WHEEL_VISIBLE / 2)),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth(),
        ) {
            items(count * WHEEL_LOOPS) { i ->
                val dist = abs(i - center)
                Box(Modifier.height(WHEEL_ITEM).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        label(i % count),
                        fontSize = if (dist == 0) 24.sp else 19.sp,
                        fontWeight = if (dist == 0) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.alpha(if (dist == 0) 1f else if (dist == 1) 0.5f else 0.25f),
                    )
                }
            }
        }
    }
}

private const val MINUTE_STEP = 5
private val TIME_PRESETS = listOf(3, 6, 7, 9, 12, 21)

/** 예약 시간 고르기: 시·분 휠(분은 5분 단위) + 자주 쓰는 시간 버튼 */
@Composable
fun TimePickDialog(initialMinuteOfDay: Int, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    var hour by remember { mutableIntStateOf(initialMinuteOfDay / 60) }
    var min5 by remember { mutableIntStateOf((initialMinuteOfDay % 60) / MINUTE_STEP) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("예약 시간") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "매일 ${dayPart(hour)} ${(hour + 11) % 12 + 1}시" + if (min5 == 0) "" else " ${min5 * MINUTE_STEP}분",
                    style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Wheel(24, hour, { "%02d".format(it) }, { hour = it }, Modifier.width(80.dp))
                    Text(":", fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp))
                    Wheel(60 / MINUTE_STEP, min5, { "%02d".format(it * MINUTE_STEP) }, { min5 = it }, Modifier.width(80.dp))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TIME_PRESETS.forEach { h ->
                        val sel = hour == h && min5 == 0
                        Box(
                            Modifier.weight(1f).clip(RoundedCornerShape(50))
                                .background(if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { hour = h; min5 = 0 }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("${h}시", fontSize = 14.sp,
                                color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(hour * 60 + min5 * MINUTE_STEP) }) { Text("확인") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

/** "1시간 30분" */
fun durationText(minutes: Int): String = listOfNotNull(
    (minutes / 60).takeIf { it > 0 }?.let { "${it}시간" },
    (minutes % 60).takeIf { it > 0 || minutes == 0 }?.let { "${it}분" },
).joinToString(" ")

/** 화면을 끄고 얼마 뒤에 할지: 시간·분 휠 (1분 단위). canLock: 보안 잠금을 쓰는 폰 */
@Composable
fun DurationPickDialog(initialMinutes: Int, canLock: Boolean, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    var hour by remember { mutableIntStateOf(initialMinutes / 60) }
    var min by remember { mutableIntStateOf(initialMinutes % 60) }
    val total = hour * 60 + min
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("화면 끄고 얼마 뒤에") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (total == 0) "1분부터 고를 수 있어요" else "${durationText(total)} 뒤 출석",
                    style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Wheel(AppSettings.MAX_SCREEN_OFF_MINUTES / 60 + 1, hour, { "$it" }, { hour = it }, Modifier.width(72.dp))
                    Text("시간", modifier = Modifier.padding(horizontal = 6.dp))
                    Wheel(60, min, { "$it" }, { min = it }, Modifier.width(72.dp))
                    Text("분", modifier = Modifier.padding(horizontal = 6.dp))
                }
                if (canLock && total >= EXTEND_UNLOCK_MINUTES) {
                    Spacer(Modifier.height(8.dp))
                    Text("잠금 해제 유지는 4시간 동안 안 쓰면 풀려요. 4시간보다 짧게 고르세요.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(total) }, enabled = total > 0) { Text("확인") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

/** 잠금 해제 유지(신뢰할 수 있는 장소)가 풀리는 시간 */
private const val EXTEND_UNLOCK_MINUTES = 4 * 60

private fun dayPart(h: Int) = when (h) {
    in 0..5 -> "새벽"; in 6..11 -> "오전"; in 12..17 -> "오후"; else -> "저녁"
}

/**
 * 매달 시작일 고르기: 달력에서 날짜를 누름. 1일 = 매일.
 * 29~31일은 없는 달이 있어 못 고름. 고른 날부터 말일까지 칠해서 보여 줌.
 */
@Composable
fun StartDayDialog(initialDay: Int, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    var day by remember { mutableIntStateOf(initialDay) }
    val today = remember { LocalDate.now() }
    var month by remember { mutableStateOf(YearMonth.from(today)) }
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("매달 시작일") },
        text = {
            Column {
                Text(
                    if (day == 1) "매일 실행" else "매달 ${day}일부터 말일까지 실행",
                    style = MaterialTheme.typography.titleMedium, color = cs.primary,
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { month = month.minusMonths(1) }) { Text("‹", fontSize = 22.sp) }
                    Text("${month.year}년 ${month.monthValue}월", textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = { month = month.plusMonths(1) }) { Text("›", fontSize = 22.sp) }
                }
                Row {
                    listOf("일", "월", "화", "수", "목", "금", "토").forEachIndexed { i, w ->
                        Text(w, textAlign = TextAlign.Center, fontSize = 13.sp, modifier = Modifier.weight(1f),
                            color = when (i) { 0 -> Color(0xFFE57373); 6 -> Color(0xFF64B5F6); else -> Color.Gray })
                    }
                }
                val lead = month.atDay(1).dayOfWeek.value % 7   // 일요일 = 0
                val len = month.lengthOfMonth()
                for (week in 0 until (lead + len + 6) / 7) {
                    Row {
                        for (col in 0..6) {
                            val d = week * 7 + col - lead + 1
                            Box(Modifier.weight(1f).aspectRatio(1f).padding(2.dp), contentAlignment = Alignment.Center) {
                                if (d in 1..len) {
                                    val pickable = d <= AppSettings.MAX_START_DAY
                                    val selected = d == day
                                    val inRange = d >= day
                                    val isToday = month == YearMonth.from(today) && d == today.dayOfMonth
                                    Box(
                                        Modifier.matchParentSize().clip(CircleShape)
                                            .background(when { selected -> cs.primary; inRange -> cs.primaryContainer; else -> Color.Transparent })
                                            .then(if (isToday && !selected) Modifier.border(1.5.dp, cs.primary, CircleShape) else Modifier)
                                            .then(if (pickable) Modifier.clickable { day = d } else Modifier),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            "$d", fontSize = 15.sp,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                            color = when {
                                                selected -> cs.onPrimary
                                                !pickable -> Color.Gray.copy(alpha = 0.5f)
                                                inRange -> cs.onPrimaryContainer
                                                else -> cs.onSurface
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(day) }) { Text("확인") } },
        dismissButton = {
            Row {
                TextButton(onClick = { day = 1 }) { Text("매일로") }
                TextButton(onClick = onDismiss) { Text("취소") }
            }
        },
    )
}
