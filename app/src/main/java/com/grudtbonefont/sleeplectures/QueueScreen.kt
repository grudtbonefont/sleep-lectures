package com.grudtbonefont.sleeplectures

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun QueueScreen(vm: MainViewModel) {
    val queue by vm.queue.collectAsState()
    val p by vm.player.collectAsState()
    @Suppress("UNUSED_VARIABLE") val idx by vm.index.collectAsState()

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Очередь: " + queue.size, color = C.Text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Text("Играет по порядку и повторяется по кругу", color = C.TextDim, fontSize = 12.sp)
            }
            SharpButton("Очистить", Icons.Filled.ClearAll, { vm.clearQueue() }, enabled = queue.isNotEmpty())
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(C.Border))
        if (queue.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text("Очередь пуста.\nНажмите на лекцию в библиотеке, чтобы добавить её. Одну лекцию можно добавить несколько раз.",
                    color = C.TextDim, fontSize = 14.sp)
            }
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(queue, key = { _, e -> e.uid }) { i, e ->
                val current = i == p.index
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 60.dp)
                        .background(if (current) C.Surface2 else C.Bg)
                        .clickable { vm.playIndex(i) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.width(3.dp).height(60.dp).background(if (current) C.Accent else C.Bg))
                    Text((i + 1).toString(), color = if (current) C.Accent else C.TextDim, fontSize = 14.sp,
                        modifier = Modifier.width(36.dp).padding(start = 10.dp))
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text(vm.titleOf(e.key), color = C.Text, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val l = vm.lecture(e.key)
                        Text((if (current) (if (p.active) "играет  ·  " else "на паузе  ·  ") else "") +
                                vm.subjectOf(e.key) + (l?.let { "  ·  " + formatTime(it.durationMs) } ?: ""),
                            color = C.TextDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    SharpIconButton(Icons.Filled.ArrowUpward, "Выше", { vm.move(i, -1) }, enabled = i > 0, size = 40)
                    SharpIconButton(Icons.Filled.ArrowDownward, "Ниже", { vm.move(i, 1) }, enabled = i < queue.size - 1, size = 40)
                    SharpIconButton(Icons.Filled.Close, "Убрать", { vm.removeAt(i) }, size = 40, tint = C.TextDim)
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(C.Surface))
            }
        }
    }
}
