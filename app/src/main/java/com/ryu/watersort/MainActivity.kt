package com.ryu.watersort

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ryu.watersort.ui.AppTheme
import java.util.Calendar

// ====================== 게임 로직 (순수 Kotlin) ======================

const val CAP = 4          // 병 용량
const val EMPTY = 2        // 빈 병 개수

// 팔레트 (원본 PAL과 동일)
val PALETTE = listOf(
    Color(0xFFFF6FA3),
    Color(0xFF5AA9E6),
    Color(0xFFFFB02E),
    Color(0xFF5FCF80),
    Color(0xFFA98FFF),
    Color(0xFFFF944D),
    Color(0xFF4ECDC4),
    Color(0xFFF06595),
)

// 병 한 개 = 색상 인덱스 리스트 (마지막 원소가 맨 위)
typealias Tube = List<Int>
typealias Board = List<Tube>

fun cloneBoard(b: Board): Board = b.map { it.toMutableList() }

/** 정렬용 정규화 키 — 솔버의 방문 집합에 사용 */
fun boardKey(b: Board): String =
    b.map { it.joinToString(",") }.sorted().joinToString("|")

data class TopRun(val color: Int, val count: Int)

fun topRun(t: Tube): TopRun? {
    if (t.isEmpty()) return null
    val c = t[t.size - 1]
    var n = 1
    var i = t.size - 2
    while (i >= 0) {
        if (t[i] == c) n++ else break
        i--
    }
    return TopRun(c, n)
}

fun canPour(b: Board, a: Int, dst: Int): Boolean {
    if (a == dst) return false
    val ta = b[a]
    val tb = b[dst]
    if (ta.isEmpty()) return false
    if (tb.size >= CAP) return false
    val tr = topRun(ta) ?: return false
    if (tb.isEmpty()) return true
    return tb[tb.size - 1] == tr.color
}

/** a -> dst 로 부음. 새 보드를 반환 */
fun doPour(b: Board, a: Int, dst: Int): Board {
    val nb = b.map { it.toMutableList() }
    val tr = topRun(nb[a]) ?: return nb
    val space = CAP - nb[dst].size
    val mv = minOf(tr.count, space)
    for (i in 0 until mv) {
        nb[dst].add(nb[a].removeAt(nb[a].size - 1))
    }
    return nb
}

fun tubeDone(t: Tube): Boolean {
    if (t.size != CAP) return false
    for (j in 1 until t.size) if (t[j] != t[0]) return false
    return true
}

fun isWon(b: Board): Boolean {
    for (t in b) {
        if (t.isEmpty()) continue
        if (t.size != CAP) return false
        for (j in 1 until t.size) if (t[j] != t[0]) return false
    }
    return true
}

/** 둘 수 있는 수가 하나라도 있는가 (데드락 감지용) */
fun anyPour(b: Board): Boolean {
    for (a in b.indices) for (dst in b.indices) if (canPour(b, a, dst)) return true
    return false
}

private const val STATE_CAP = 30000

/** DFS 로 풀이 가능 여부 확인 (원본 solvable 포팅) */
fun solvable(start: Board): Boolean {
    val seen = HashSet<String>()
    val stack = ArrayDeque<Board>()
    stack.addLast(cloneBoard(start))
    var cnt = 0
    while (stack.isNotEmpty()) {
        val st = stack.removeLast()
        val k = boardKey(st)
        if (seen.contains(k)) continue
        seen.add(k)
        cnt++
        if (cnt > STATE_CAP) return false
        if (isWon(st)) return true
        for (a in st.indices) for (dst in st.indices) {
            if (canPour(st, a, dst)) {
                val ns = doPour(st, a, dst)
                if (!seen.contains(boardKey(ns))) stack.addLast(ns)
            }
        }
    }
    return false
}

/** mulberry32 결정적 RNG — 일일 퍼즐 전원 동일 보장 */
fun makeRng(seed: Long): () -> Double {
    var s = seed and 0xFFFFFFFFL
    return {
        s = (s + 0x6D2B79F5L) and 0xFFFFFFFFL
        var t = s
        t = (t xor (t ushr 15)) * (1L or s) and 0xFFFFFFFFL
        t = (t + ((t xor (t ushr 7)) * (61L or t) and 0xFFFFFFFFL)) and 0xFFFFFFFFL
        t = t xor (t ushr 14)
        (t and 0xFFFFFFFFL).toDouble() / 4294967296.0
    }
}

fun todayKey(): Long {
    val c = Calendar.getInstance()
    return (c.get(Calendar.YEAR) * 10000 +
        (c.get(Calendar.MONTH) + 1) * 100 +
        c.get(Calendar.DAY_OF_MONTH)).toLong()
}

fun yesterdayKey(): Long {
    val c = Calendar.getInstance()
    c.add(Calendar.DAY_OF_MONTH, -1)
    return (c.get(Calendar.YEAR) * 10000 +
        (c.get(Calendar.MONTH) + 1) * 100 +
        c.get(Calendar.DAY_OF_MONTH)).toLong()
}

/** 한 판 배분 — 색상 colors개 × CAP 토막을 섞어 병에 채우고 빈 병 empties개 추가 */
fun dealOnce(colors: Int, rng: () -> Double, empties: Int = EMPTY): Board {
    val pool = ArrayList<Int>()
    for (c in 0 until colors) for (k in 0 until CAP) pool.add(c)
    for (i in pool.size - 1 downTo 1) {
        val j = (rng() * (i + 1)).toInt()
        val tmp = pool[i]; pool[i] = pool[j]; pool[j] = tmp
    }
    val tb = ArrayList<MutableList<Int>>()
    for (ti in 0 until colors) {
        tb.add(pool.subList(ti * CAP, ti * CAP + CAP).toMutableList())
    }
    for (e in 0 until empties) tb.add(mutableListOf())
    return tb
}

/** 풀이 가능하고 시작부터 완료 상태가 아닌 보드를 생성 */
fun generate(colors: Int, daily: Boolean, dailyKey: Long): Board {
    if (daily) {
        val base = dailyKey and 0xFFFFFFFFL
        var idx = 0L
        var cand: Board
        do {
            val seed = (base * 131542391L + idx * 2654435761L) and 0xFFFFFFFFL
            val rng = makeRng(seed)
            cand = dealOnce(colors, rng)
            idx++
        } while ((isWon(cand) || !solvable(cand)) && idx < 200)
        return cand
    } else {
        var tries = 0
        var cand: Board
        val rng = { Math.random() }
        do {
            tries++
            cand = dealOnce(colors, rng)
        } while ((isWon(cand) || !solvable(cand)) && tries < 60)
        return cand
    }
}

// ====================== 스테이지(레벨) 모드 ======================

/** 팔레트로 표현 가능한 최대 색상 수 (렌더러/제너레이터 한계) */
val MAX_COLORS = PALETTE.size   // = 8

/** 스테이지 번호 → (색상 수, 빈 병 수) — 올라갈수록 어려워짐 */
data class StageSpec(val colors: Int, val empties: Int)

fun stageSpec(stage: Int): StageSpec {
    val s = stage.coerceAtLeast(1)
    // 색: 3에서 시작해 2판마다 1색씩 증가, 팔레트 한계까지
    val colors = (3 + (s - 1) / 2).coerceIn(3, MAX_COLORS)
    // 빈 병: 초중반 2개, 고난도(24판 초과)에서 1개로 축소
    val empties = if (s > 24) 1 else 2
    return StageSpec(colors, empties)
}

/** 스테이지 안정 해시 — 같은 스테이지는 항상 같은 시드(=같은 퍼즐) */
fun stageSeed(stage: Int): Long {
    // "stage_N" 문자열의 안정 해시를 32비트로 환원
    val str = "stage_$stage"
    var h = 2166136261L            // FNV-1a 32bit offset basis
    for (ch in str) {
        h = (h xor ch.code.toLong()) and 0xFFFFFFFFL
        h = (h * 16777619L) and 0xFFFFFFFFL
    }
    return h
}

/** 결정적 스테이지 퍼즐 — 항상 풀이 가능하고 완료 상태가 아님 (generate의 daily 분기를 미러) */
fun generateStage(stage: Int): Board {
    val spec = stageSpec(stage)
    val base = stageSeed(stage)
    var idx = 0L
    var cand: Board
    do {
        val seed = (base * 131542391L + idx * 2654435761L) and 0xFFFFFFFFL
        val rng = makeRng(seed)
        cand = dealOnce(spec.colors, rng, spec.empties)
        idx++
    } while ((isWon(cand) || !solvable(cand)) && idx < 400)
    return cand
}

// ====================== 저장 (SharedPreferences) ======================

class Store(ctx: Context) {
    private val sp: SharedPreferences =
        ctx.getSharedPreferences("watersort", Context.MODE_PRIVATE)

    fun bestKey(daily: Boolean, colors: Int): String =
        if (daily) "best_daily" else "best_$colors"

    fun getBest(daily: Boolean, colors: Int): Int = sp.getInt(bestKey(daily, colors), 0)
    fun setBest(daily: Boolean, colors: Int, v: Int) =
        sp.edit().putInt(bestKey(daily, colors), v).apply()

    var streak: Int
        get() = sp.getInt("streak", 0)
        set(v) = sp.edit().putInt("streak", v).apply()

    var cleared: Int
        get() = sp.getInt("cleared", 0)
        set(v) = sp.edit().putInt("cleared", v).apply()

    var dailyDone: Long
        get() = sp.getLong("daily_done", 0L)
        set(v) = sp.edit().putLong("daily_done", v).apply()

    // 스테이지: 해금된 최고 스테이지(이 번호까지 도전 가능)
    var stageMax: Int
        get() = sp.getInt("watersort_stage_max", 1)
        set(v) = sp.edit().putInt("watersort_stage_max", v).apply()

    // 모드/현재 위치 복원용: 0=자유, 1=오늘의 퍼즐, 2=스테이지
    var lastMode: Int
        get() = sp.getInt("last_mode", 0)
        set(v) = sp.edit().putInt("last_mode", v).apply()

    var lastColors: Int
        get() = sp.getInt("last_colors", 4)
        set(v) = sp.edit().putInt("last_colors", v).apply()

    var currentStage: Int
        get() = sp.getInt("current_stage", 1)
        set(v) = sp.edit().putInt("current_stage", v).apply()

    // 스테이지별 최소 이동 기록
    fun getStageBest(stage: Int): Int = sp.getInt("best_stage_$stage", 0)
    fun setStageBest(stage: Int, v: Int) =
        sp.edit().putInt("best_stage_$stage", v).apply()
}

// ====================== UI ======================

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AppTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Color(0xFFFFF3F8)
                ) {
                    WaterSortGame()
                }
            }
        }
    }
}

// 모드: 0=자유, 1=오늘의 퍼즐, 2=스테이지
private const val MODE_FREE = 0
private const val MODE_DAILY = 1
private const val MODE_STAGE = 2

private data class WinInfo(
    val moves: Int,
    val record: Boolean,
    val total: Int,
    val daily: Boolean,
    val streak: Int,
    val alreadyDone: Boolean,
    val stageMode: Boolean = false,
    val stage: Int = 0,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WaterSortGame() {
    val ctx = LocalContext.current
    val store = remember { Store(ctx) }

    var mode by remember { mutableStateOf(MODE_FREE) }
    var colors by remember { mutableStateOf(4) }
    var daily by remember { mutableStateOf(false) }
    var dailyKey by remember { mutableStateOf(0L) }
    var stage by remember { mutableStateOf(1) }
    var stageMax by remember { mutableStateOf(store.stageMax) }

    var tubes by remember { mutableStateOf<Board>(emptyList()) }
    var initial by remember { mutableStateOf<Board>(emptyList()) }
    var moves by remember { mutableStateOf(0) }
    var sel by remember { mutableStateOf(-1) }
    var won by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf<List<Board>>(emptyList()) }

    var best by remember { mutableStateOf(0) }
    var streak by remember { mutableStateOf(store.streak) }
    var cleared by remember { mutableStateOf(store.cleared) }

    var toastMsg by remember { mutableStateOf("") }
    var winInfo by remember { mutableStateOf<WinInfo?>(null) }

    fun refreshBest() {
        best = if (mode == MODE_STAGE) store.getStageBest(stage)
        else store.getBest(daily, colors)
    }

    fun newGame(useColors: Int, useDaily: Boolean) {
        mode = if (useDaily) MODE_DAILY else MODE_FREE
        colors = useColors
        daily = useDaily
        dailyKey = if (useDaily) todayKey() else 0L
        val board = generate(useColors, useDaily, dailyKey)
        tubes = board
        initial = cloneBoard(board)
        moves = 0
        sel = -1
        won = false
        history = emptyList()
        toastMsg = ""
        refreshBest()
        streak = store.streak
        cleared = store.cleared
        // 모드/위치 영속화
        store.lastMode = mode
        store.lastColors = colors
    }

    fun newStage(n: Int) {
        val target = n.coerceIn(1, store.stageMax)
        mode = MODE_STAGE
        daily = false
        stage = target
        val spec = stageSpec(target)
        colors = spec.colors
        val board = generateStage(target)
        tubes = board
        initial = cloneBoard(board)
        moves = 0
        sel = -1
        won = false
        history = emptyList()
        toastMsg = ""
        refreshBest()
        streak = store.streak
        cleared = store.cleared
        store.lastMode = MODE_STAGE
        store.currentStage = target
    }

    // 최초 1회 생성 — 마지막 모드 복원
    LaunchedEffect(Unit) {
        if (tubes.isEmpty()) {
            when (store.lastMode) {
                MODE_STAGE -> newStage(store.currentStage)
                MODE_DAILY -> newGame(6, true)
                else -> newGame(store.lastColors, false)
            }
        }
    }

    fun handleWin() {
        won = true
        val stageMode = mode == MODE_STAGE
        val prev = if (stageMode) store.getStageBest(stage) else store.getBest(daily, colors)
        val record = prev == 0 || moves < prev
        if (record) {
            if (stageMode) store.setStageBest(stage, moves)
            else store.setBest(daily, colors, moves)
        }
        val total = store.cleared + 1
        store.cleared = total
        cleared = total
        // 스테이지 클리어 → 다음 스테이지 해금
        if (stageMode && stage + 1 > store.stageMax) {
            store.stageMax = stage + 1
            stageMax = stage + 1
        }
        var alreadyDone = false
        var newStreak = store.streak
        if (daily) {
            val lastDone = store.dailyDone
            if (lastDone != dailyKey) {
                val y = yesterdayKey()
                newStreak = if (lastDone == y) store.streak + 1 else 1
                store.streak = newStreak
                store.dailyDone = dailyKey
                streak = newStreak
            } else {
                alreadyDone = true
                newStreak = store.streak
            }
        }
        refreshBest()
        winInfo = WinInfo(moves, record, total, daily, newStreak, alreadyDone, stageMode, stage)
    }

    fun tap(i: Int) {
        if (won) return
        if (sel == -1) {
            if (tubes[i].isNotEmpty()) sel = i
            return
        }
        if (sel == i) {
            sel = -1
            return
        }
        if (canPour(tubes, sel, i)) {
            history = history + listOf(cloneBoard(tubes))
            tubes = doPour(tubes, sel, i)
            moves++
            sel = -1
            if (isWon(tubes)) {
                handleWin()
            } else if (!anyPour(tubes)) {
                toastMsg = "😵 막혔어요! ↩️ 되돌리기나 🔄 처음으로"
            }
        } else {
            sel = if (tubes[i].isNotEmpty()) i else -1
        }
    }

    fun undo() {
        if (won || history.isEmpty()) return
        tubes = history.last()
        history = history.dropLast(1)
        moves = maxOf(0, moves - 1)
        sel = -1
        toastMsg = ""
    }

    fun reset() {
        tubes = cloneBoard(initial)
        moves = 0
        sel = -1
        won = false
        history = emptyList()
        toastMsg = ""
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "🧪 물 정렬 퍼즐",
                fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Color(0xFFFF6FA3)
            )
            Text(
                "같은 색끼리 모아 한 병에! 위 색이 같거나 빈 병에만 부을 수 있어요 ✨",
                fontSize = 12.sp,
                color = Color(0xFF9B8AAD),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
            )

            // HUD
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                modifier = Modifier.fillMaxWidth()
            ) {
                Pill("👣", moves.toString())
                Pill("🏆 최소", if (best > 0) "${best}수" else "—")
                if (mode == MODE_STAGE) {
                    Pill("🧩 색", colors.toString())
                } else {
                    Pill("🔥 연속", streak.toString())
                }
                Pill("🎯", "${cleared}판")
            }

            Spacer(Modifier.height(10.dp))

            // 모드 선택 (자유 · 오늘의 퍼즐 · 스테이지)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
                modifier = Modifier.fillMaxWidth()
            ) {
                ModeChip("🎮 자유", active = mode == MODE_FREE) {
                    if (mode != MODE_FREE) {
                        // 자유 모드는 4/6/8만 — 직전 자유 난이도 복원
                        val c = if (colors == 4 || colors == 6 || colors == 8) colors else store.lastColors
                        newGame(c, false)
                    }
                }
                ModeChip("📅 오늘의 퍼즐", active = mode == MODE_DAILY, daily = true) {
                    if (mode != MODE_DAILY) newGame(6, true)
                }
                ModeChip("🏁 스테이지", active = mode == MODE_STAGE) {
                    if (mode != MODE_STAGE) newStage(store.currentStage)
                }
            }

            Spacer(Modifier.height(8.dp))

            when (mode) {
                MODE_FREE -> {
                    // 난이도 선택
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        DiffChip("🌱 쉬움", active = colors == 4) { newGame(4, false) }
                        DiffChip("🌼 보통", active = colors == 6) { newGame(6, false) }
                        DiffChip("🌟 어려움", active = colors == 8) { newGame(8, false) }
                    }
                }
                MODE_DAILY -> {
                    Text(
                        "📅 오늘의 퍼즐 · 전 세계 같은 문제로 연속 도전!",
                        fontSize = 12.sp,
                        color = Color(0xFFC98A10),
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                }
                MODE_STAGE -> {
                    // 스테이지 네비게이션 ◀ N ▶
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        NavArrow("◀", enabled = stage > 1) {
                            if (stage > 1) newStage(stage - 1)
                        }
                        Surface(
                            color = Color(0xFFFF6FA3),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                "스테이지 $stage  ·  최고 ${stageMax}",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
                            )
                        }
                        // 해금된 범위(=stageMax)까지만 이동 가능
                        NavArrow("▶", enabled = stage < stageMax) {
                            if (stage < stageMax) newStage(stage + 1)
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // 병 영역 (카드)
            Surface(
                color = Color.White,
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.wrapContentHeight()
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier
                        .padding(18.dp)
                        .widthIn(max = 420.dp)
                ) {
                    tubes.forEachIndexed { i, t ->
                        TubeView(
                            tube = t,
                            selected = sel == i,
                            done = tubeDone(t),
                            onClick = { tap(i) }
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // 버튼
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 340.dp)
            ) {
                GameButton("↩️ 한 수", Color(0xFFFFC93C), Color(0xFF7A5A10), Modifier.weight(1f)) { undo() }
                GameButton("🔄 리셋", Color(0xFFA98FFF), Color.White, Modifier.weight(1f)) { reset() }
                when (mode) {
                    MODE_STAGE -> GameButton("⏭️ 다음", Color(0xFF5FCF80), Color.White, Modifier.weight(1f)) {
                        if (stage < stageMax) newStage(stage + 1)
                    }
                    MODE_DAILY -> GameButton("🎮 자유로", Color(0xFF5FCF80), Color.White, Modifier.weight(1f)) {
                        newGame(colors, false)
                    }
                    else -> GameButton("🎲 새 퍼즐", Color(0xFF5FCF80), Color.White, Modifier.weight(1f)) {
                        newGame(colors, false)
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Text(
                "병을 탭해서 고르고, 부을 병을 다시 탭 · 빈 병으로 정렬\n🏁 스테이지는 깰수록 어려워져요 · 📅 오늘의 퍼즐은 매일 한 판!\nPixelPop Games · v.1.1 · 오프라인 동작",
                fontSize = 11.sp,
                color = Color(0xFFB3A5C4),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        // 토스트
        AnimatedVisibility(
            visible = toastMsg.isNotEmpty(),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 22.dp)
        ) {
            Surface(
                color = Color(0xFF5A4A6A),
                shape = RoundedCornerShape(999.dp)
            ) {
                Text(
                    toastMsg,
                    color = Color.White,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                )
            }
        }

        // 승리 오버레이
        val wi = winInfo
        if (wi != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xEEFFEEF7)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(24.dp)
                ) {
                    Text(
                        "🎉 정렬 완료!",
                        fontSize = 32.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFFFF6FA3)
                    )
                    Spacer(Modifier.height(12.dp))
                    val sb = StringBuilder()
                    sb.append("${wi.moves}수 만에 정렬 완료!")
                    if (wi.record) sb.append(" 🏆 최소 이동 신기록!")
                    if (wi.stageMode) {
                        sb.append("\n🏁 스테이지 ${wi.stage} 클리어!")
                    } else if (wi.daily) {
                        if (wi.alreadyDone) sb.append("\n오늘의 퍼즐은 이미 완료했어요 😊")
                        else sb.append("\n📅 오늘의 퍼즐 완료 · 🔥 연속 ${wi.streak}일")
                    }
                    sb.append("\n🎯 누적 ${wi.total}판")
                    Text(
                        sb.toString(),
                        fontSize = 15.sp,
                        color = Color(0xFF8A7A9C),
                        textAlign = TextAlign.Center,
                        lineHeight = 24.sp
                    )
                    Spacer(Modifier.height(16.dp))
                    val winLabel = when {
                        wi.stageMode -> "다음 스테이지 ▶"
                        wi.daily -> "🎮 자유 퍼즐로"
                        else -> "🎲 다음 퍼즐"
                    }
                    GameButton(
                        winLabel,
                        Color(0xFF5AA9E6),
                        Color.White,
                        Modifier.widthIn(min = 180.dp)
                    ) {
                        winInfo = null
                        when {
                            wi.stageMode -> newStage(wi.stage + 1)
                            daily -> newGame(4, false)
                            else -> newGame(colors, false)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun Pill(label: String, value: String) {
    Surface(
        color = Color.White,
        shape = RoundedCornerShape(999.dp),
        border = androidx.compose.foundation.BorderStroke(2.dp, Color(0xFFF0E3F3))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("$label ", fontSize = 12.5f.sp, fontWeight = FontWeight.Bold, color = Color(0xFF5A4A6A))
            Text(value, fontSize = 12.5f.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFF6FA3))
        }
    }
}

@Composable
fun DiffChip(
    label: String,
    active: Boolean,
    daily: Boolean = false,
    onClick: () -> Unit
) {
    val bg = when {
        active && daily -> Color(0xFFFFC93C)
        active -> Color(0xFFFF6FA3)
        else -> Color.White
    }
    val fg = when {
        active && daily -> Color(0xFF7A5A10)
        active -> Color.White
        daily -> Color(0xFFC98A10)
        else -> Color(0xFF8A7A9C)
    }
    val borderColor = when {
        active && daily -> Color(0xFFFFC93C)
        active -> Color(0xFFFF6FA3)
        daily -> Color(0xFFFFD166)
        else -> Color(0xFFE8D9F3)
    }
    Surface(
        color = bg,
        shape = RoundedCornerShape(999.dp),
        border = androidx.compose.foundation.BorderStroke(2.dp, borderColor),
        modifier = Modifier.clickable { onClick() }
    ) {
        Text(
            label,
            fontSize = 12.5f.sp,
            fontWeight = FontWeight.Bold,
            color = fg,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
        )
    }
}

@Composable
fun ModeChip(
    label: String,
    active: Boolean,
    daily: Boolean = false,
    onClick: () -> Unit
) {
    // 모드 선택 칩 — DiffChip과 동일한 스타일 재사용
    DiffChip(label = label, active = active, daily = daily, onClick = onClick)
}

@Composable
fun NavArrow(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val bg = if (enabled) Color(0xFFA98FFF) else Color(0xFFE8D9F3)
    val fg = if (enabled) Color.White else Color(0xFFBCA9D6)
    Surface(
        color = bg,
        shape = RoundedCornerShape(999.dp),
        modifier = Modifier
            .size(40.dp)
            .then(if (enabled) Modifier.clickable { onClick() } else Modifier)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, color = fg, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
        }
    }
}

@Composable
fun TubeView(
    tube: Tube,
    selected: Boolean,
    done: Boolean,
    onClick: () -> Unit
) {
    val lift by animateDpAsState(
        targetValue = if (selected) (-12).dp else 0.dp,
        animationSpec = tween(120),
        label = "lift"
    )
    val borderColor = when {
        selected -> Color(0xFFFF6FA3)
        done -> Color(0xFF5FCF80)
        else -> Color(0xFFE0CFE8)
    }
    Box(
        modifier = Modifier
            .padding(top = 12.dp)
            .offset(y = lift)
    ) {
        Column(
            modifier = Modifier
                .width(46.dp)
                .height(170.dp)
                .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomStart = 22.dp, bottomEnd = 22.dp))
                .border(
                    width = 4.dp,
                    color = borderColor,
                    shape = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomStart = 22.dp, bottomEnd = 22.dp)
                )
                .background(Color(0xFFFBF8FF))
                .clickable { onClick() },
            verticalArrangement = Arrangement.Bottom
        ) {
            // 위에서부터 빈 칸, 아래로 갈수록 채워진 색.
            // tube의 마지막 원소가 맨 위 색이므로 표시 순서를 뒤집어 위->아래로 그린다.
            val segs = CAP
            for (s in segs - 1 downTo 0) {
                val color = if (s < tube.size) PALETTE[tube[s]] else Color.Transparent
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(color)
                )
            }
        }
    }
}

@Composable
fun GameButton(
    label: String,
    bg: Color,
    fg: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        color = bg,
        shape = RoundedCornerShape(999.dp),
        modifier = modifier.clickable { onClick() }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(label, color = fg, fontSize = 13.5f.sp, fontWeight = FontWeight.ExtraBold)
        }
    }
}
