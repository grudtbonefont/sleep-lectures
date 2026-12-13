package com.grudtbonefont.sleeplectures

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun LibraryScreen(vm: MainViewModel) {
    val ctx = LocalContext.current
    val index by vm.index.collectAsState()
    val up by vm.update.collectAsState()
    val expanded by vm.expanded.collectAsState()
    @Suppress("UNUSED_VARIABLE") val dv by vm.downloadVersion.collectAsState()
    var toDelete by remember { mutableStateOf<RemoteLecture?>(null) }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SharpButton("Обновить", Icons.Filled.Refresh, { vm.refresh() }, enabled = !up.running, filled = true)
                Spacer(Modifier.width(12.dp))
                val idx = index
                val info = if (idx == null) "Нажмите «Обновить», чтобы загрузить лекции"
                else {
                    val d = idx.lectures.count { vm.repo.isDownloaded(it.key) }
                    "Скачано " + d + " из " + idx.lectures.size
                }
                Text(info, color = C.TextDim, fontSize = 13.sp, modifier = Modifier.weight(1f))
            }
            if (up.running) {
                Spacer(Modifier.height(10.dp))
                Text(up.label, color = C.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                SharpProgress(up.progress)
                Text(Math.round(up.progress * 100).toString() + "%", color = C.TextDim, fontSize = 12.sp)
            } else if (up.message.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(up.message, color = C.TextDim, fontSize = 13.sp)
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(C.Border))
        val idx = index
        if (idx == null || idx.lectures.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text("Лекций пока нет", color = C.TextDim)
            }
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize()) {
            idx.subjects.forEach { subj ->
                val lectures = idx.lectures.filter { it.subjectId == subj.id }
                if (lectures.isEmpty()) return@forEach
                val open = subj.id in expanded
                item(key = "s_" + subj.id) {
                    Row(
                        Modifier.fillMaxWidth().height(52.dp).background(C.Surface)
                            .clickable { vm.expanded.value = if (open) expanded - subj.id else expanded + subj.id }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(if (open) Icons.Filled.FolderOpen else Icons.Filled.Folder, null, tint = C.TextDim, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(subj.name, color = C.Text, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        Text(lectures.size.toString(), color = C.TextDim, fontSize = 13.sp)
                        Spacer(Modifier.width(6.dp))
                        Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null, tint = C.TextDim)
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(C.Bg))
                }
                if (open) items(lectures, key = { "l_" + it.key }) { l ->
                    val downloaded = vm.repo.isDownloaded(l.key)
                    val outdated = downloaded && vm.repo.needsUpdate(l)
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 60.dp)
                            .clickable {
                                if (vm.addToQueue(l)) Toast.makeText(ctx, "Добавлено в очередь", Toast.LENGTH_SHORT).show()
                                else vm.downloadOne(l)
                            }
                            .padding(start = 44.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            Text(l.title, color = C.Text, fontSize = 15.sp)
                            val st = when {
                                !downloaded -> "не скачана"
                                outdated -> "есть обновление"
                                else -> "скачана"
                            }
                            Text(formatTime(l.durationMs) + "  ·  " + st, color = C.TextDim, fontSize = 12.sp)
                        }
                        if (downloaded) {
                            SharpIconButton(Icons.Filled.PlaylistAdd, "В очередь", {
                                vm.addToQueue(l)
                                Toast.makeText(ctx, "Добавлено в очередь", Toast.LENGTH_SHORT).show()
                            })
                            SharpIconButton(Icons.Filled.Delete, "Удалить", { toDelete = l }, tint = C.TextDim)
                        } else {
                            SharpIconButton(Icons.Filled.Download, "Скачать", { vm.downloadOne(l) }, enabled = !up.running)
                        }
                    }
                    Box(Modifier.fillMaxWidth().padding(start = 44.dp).height(1.dp).background(C.Surface))
                }
            }
        }
    }

    toDelete?.let { l ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            shape = RectangleShape,
            containerColor = C.Surface,
            title = { Text("Удалить лекцию?", color = C.Text) },
            text = { Text("«" + l.title + "» будет удалена с телефона и из очереди. Скачать снова можно кнопкой «Обновить».", color = C.TextDim) },
            confirmButton = { SharpButton("Удалить", Icons.Filled.Delete, { vm.deleteLecture(l); toDelete = null }, filled = true) },
            dismissButton = { SharpButton("Отмена", null, { toDelete = null }) },
        )
    }
}
