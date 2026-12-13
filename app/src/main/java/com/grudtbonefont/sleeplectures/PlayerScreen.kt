package com.grudtbonefont.sleeplectures

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun PlayerScreen(vm: MainViewModel) {
    val p by vm.player.collectAsState()
    val speed by vm.speed.collectAsState()
    val content by vm.content.collectAsState()
    var dragging by remember { mutableStateOf<Float?>(null) }

    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        Spacer(Modifier.height(12.dp))
        val key = p.currentKey
        Text(key?.let { vm.titleOf(it) } ?: "Ничего не выбрано", color = C.Text, fontSize = 18.sp,
            fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(key?.let { vm.subjectOf(it) } ?: "Добавьте лекции в очередь из библиотеки", color = C.TextDim, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))

        val dur = p.durationMs.coerceAtLeast(1)
        val shown = dragging ?: (p.positionMs.toFloat() / dur)
        SharpSlider(shown, { dragging = it }, onFinished = {
            dragging?.let { vm.seekTo((it * dur).toLong()) }
            dragging = null
        })
        Row(Modifier.fillMaxWidth()) {
            Text(formatTime((shown * dur).toLong()), color = C.TextDim, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(formatTime(p.durationMs), color = C.TextDim, fontSize = 12.sp)
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            SharpIconButton(Icons.Filled.SkipPrevious, "Предыдущая", { vm.prev() }, size = 48)
            CtrlButton(Icons.Filled.FastRewind, "−15 с") { vm.seekBy(-15000) }
            Box(
                Modifier.size(64.dp).background(C.Accent),
                contentAlignment = Alignment.Center
            ) {
                SharpIconButton(if (p.active) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    if (p.active) "Пауза" else "Играть", { vm.playPause() }, size = 64, tint = C.Bg)
            }
            CtrlButton(Icons.Filled.FastForward, "+15 с") { vm.seekBy(15000) }
            SharpIconButton(Icons.Filled.SkipNext, "Следующая", { vm.next() }, size = 48)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SharpButton("Стоп", Icons.Filled.Stop, { vm.stop() }, Modifier.weight(1f))
            Row(
                Modifier.weight(1.4f).height(44.dp).border(1.dp, C.Border),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SharpIconButton(Icons.Filled.Remove, "Медленнее", { vm.setSpeed(speed - 0.05f) })
                Text(String.format("%.2fx", speed), color = C.Text, fontSize = 15.sp,
                    modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                SharpIconButton(Icons.Filled.Add, "Быстрее", { vm.setSpeed(speed + 0.05f) })
            }
            SharpButton("1x", null, { vm.setSpeed(1f) })
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().weight(1f).background(C.Surface).border(1.dp, C.Border)) {
            KaraokeText(content, p.positionMs, onSeek = { vm.seekTo(it) })
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun CtrlButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        SharpIconButton(icon, label, onClick, size = 48)
        Text(label, color = C.TextDim, fontSize = 11.sp)
    }
}

private data class Para(val start: Int, val end: Int, val heading: Boolean)

private fun findWord(words: List<Word>, pos: Long): Int {
    var lo = 0
    var hi = words.size - 1
    var ans = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (words[mid].start <= pos) { ans = mid; lo = mid + 1 } else hi = mid - 1
    }
    return ans
}

@Composable
fun KaraokeText(content: LectureContent?, positionMs: Long, onSeek: (Long) -> Unit) {
    if (content == null || content.text.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
            Text("Здесь будет текст лекции с подсветкой", color = C.TextDim, fontSize = 14.sp)
        }
        return
    }
    val text = content.text
    val words = content.timings.words
    val paras = remember(content) {
        val headStarts = content.timings.segments.filter { it.kind == "heading" }.map { it.cs }.toSet()
        val out = mutableListOf<Para>()
        var s = 0
        while (s <= text.length) {
            var e = text.indexOf('\n', s)
            if (e < 0) e = text.length
            if (e > s) out += Para(s, e, s in headStarts)
            s = e + 1
        }
        out
    }
    val wi = findWord(words, positionMs)
    // если слово уже закончилось, а следующее ещё не началось (пауза) — подсветку снимаем, но слово считаем прочитанным
    val cur = if (wi >= 0) words[wi] else null
    val curActive = cur != null && positionMs <= cur.end + 150
    val readUpTo = when {
        cur == null -> 0
        curActive -> cur.cs
        else -> cur.ce
    }
    val curPara = if (cur == null) 0 else paras.indexOfFirst { cur.cs < it.end }.coerceAtLeast(0)
    val layouts = remember(content) { mutableMapOf<Int, TextLayoutResult>() }
    val listState = rememberLazyListState()
    var viewH by remember { mutableIntStateOf(0) }
    val curLine = cur?.let { w ->
        layouts[curPara]?.let { l -> l.getLineForOffset((w.cs - paras[curPara].start).coerceIn(0, l.layoutInput.text.length)) }
    } ?: 0

    LaunchedEffect(content.key, curPara, curLine) {
        if (cur == null || listState.isScrollInProgress) return@LaunchedEffect
        val top = layouts[curPara]?.getLineTop(curLine)?.toInt() ?: 0
        listState.animateScrollToItem(curPara, (top - viewH / 3).coerceAtLeast(0))
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().onSizeChanged { viewH = it.height },
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
    ) {
        itemsIndexed(paras) { i, para ->
            val ann = buildAnnotatedString {
                val a = para.start
                val b = para.end
                val r = readUpTo.coerceIn(a, b)
                withStyle(SpanStyle(color = C.TextRead)) { append(text.substring(a, r)) }
                if (cur != null && curActive && cur.cs >= a && cur.cs < b) {
                    val ce = cur.ce.coerceAtMost(b)
                    withStyle(SpanStyle(color = C.Accent, background = C.Highlight, fontWeight = FontWeight.SemiBold)) {
                        append(text.substring(cur.cs, ce))
                    }
                    withStyle(SpanStyle(color = C.Text)) { append(text.substring(ce, b)) }
                } else {
                    withStyle(SpanStyle(color = C.Text)) { append(text.substring(r, b)) }
                }
            }
            Text(
                ann,
                fontSize = if (para.heading) 20.sp else 17.sp,
                lineHeight = if (para.heading) 26.sp else 25.sp,
                fontWeight = if (para.heading) FontWeight.Bold else FontWeight.Normal,
                onTextLayout = { layouts[i] = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = if (para.heading && i > 0) 14.dp else 0.dp, bottom = 10.dp)
                    .pointerInput(content.key, i) {
                        detectTapGestures { pos ->
                            val l = layouts[i] ?: return@detectTapGestures
                            val off = l.getOffsetForPosition(pos) + para.start
                            val w = words.firstOrNull { it.ce > off } ?: return@detectTapGestures
                            onSeek(w.start)
                        }
                    }
            )
        }
    }
}
