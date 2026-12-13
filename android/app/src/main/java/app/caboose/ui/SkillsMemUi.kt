package app.caboose.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.skills.SkillText
import app.caboose.skills.SkillsVm

/** A Nowledge Mem skill in the Skills list. Read only here. */
@Composable
fun MemRow(m: SkillsVm.MemItem, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable(onClick = onOpen).padding(start = if (m.shadowed) 20.dp else 0.dp, top = 10.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Lamp(if (m.shadowed) C.text3 else C.green, 10.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(m.row.name, style = T.monoB, color = C.text)
            Text(if (m.shadowed) "A skill with this name is on this phone." else m.row.description, style = T.small.copy(fontSize = 13.sp), color = C.text2, maxLines = upTo(2), overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Tag("MEM"); if (m.shadowed) Tag("SHADOWED") }
        }
    }
    Rule()
}

@Composable
fun ColumnScope.MemSkillDetail(vm: SkillsVm, name: String) {
    val items by vm.memItems.collectAsStateWithLifecycle()
    val open by vm.memSkill.collectAsStateWithLifecycle()
    val it = items.firstOrNull { m -> m.row.name == name }
    ScreenBar(name, leading = { IconBtn(Ic.Back, "Back") { vm.home() } })
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Tag("MEM"); if (it?.shadowed == true) Tag("SHADOWED") }
        Text("From Nowledge Mem. Read only.", style = T.small, color = C.text2)
        if (it != null) Column { Stencil("When to use"); Text(it.row.description, style = T.body, color = C.text) }
        open?.let { m ->
            Column { Stencil("Steps"); Text(m.content.body, style = T.small, color = C.text); Text("${SkillText.tokensOf(m.content.body)} tokens", style = T.small, color = C.text3) }
            if (m.content.allowedTools.isNotEmpty()) Column { Stencil("Needs"); m.content.allowedTools.forEach { n -> Text("$n  ${vm.level(n) ?: "NOT AVAILABLE HERE"}", style = T.mono, color = C.text2) } }
            OutlineButton("Copy to my skills") { vm.copyMem(m) }
        }
    }
}
