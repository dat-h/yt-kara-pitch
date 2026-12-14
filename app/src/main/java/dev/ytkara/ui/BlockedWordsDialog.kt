package dev.ytkara.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.ytkara.extract.BlocklistStore

/**
 * The blocked words on the TV: videos with any of them in the title are left out of every search.
 * "Add a word" opens the keyboard; OK on a word asks to stop blocking it. [onClose] says whether
 * the list changed, so the results shown can be searched again.
 */
@Composable
fun BlockedWordsDialog(blocklist: BlocklistStore, onClose: (changed: Boolean) -> Unit) {
    var terms by remember { mutableStateOf(blocklist.terms) }
    var draft by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var changed by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<String?>(null) }
    val fieldFocus = remember { FocusRequester() }
    val keepFocus = remember { FocusRequester() }
    // The field at first and after the "Stop blocking?" question; Keep blocking while it's asked.
    LaunchedEffect(removing) { if (removing != null) keepFocus.requestFocus() else fieldFocus.requestFocus() }

    fun add() {
        try {
            terms = blocklist.add(draft)
            draft = ""
            error = null
            changed = true
        } catch (e: BlocklistStore.Failure) {
            error = e.message
        }
    }

    Dialog(onDismissRequest = { if (removing != null) removing = null else onClose(changed) }) {
        Column(
            Modifier
                .width(620.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Kara.Surface)
                .padding(28.dp),
        ) {
            Text("BLOCKED WORDS", color = Kara.Pink, fontSize = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                "Search results with any of these words in the title are hidden, here and on every phone.",
                color = Kara.TextDim, fontSize = 15.sp,
            )

            val confirm = removing
            if (confirm != null) {
                Spacer(Modifier.height(20.dp))
                Text("Stop blocking “$confirm”?", color = Kara.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FocusPill("Keep blocking", selected = false, modifier = Modifier.focusRequester(keepFocus)) { removing = null }
                    FocusPill("Stop blocking", selected = false) {
                        terms = blocklist.remove(confirm)
                        changed = true
                        removing = null
                    }
                }
            } else {
                Spacer(Modifier.height(18.dp))
                TvTextField(
                    value = draft,
                    onValueChange = { draft = it.take(BlocklistStore.MAX_TERM_LENGTH) },
                    placeholder = "Add a word",
                    imeAction = ImeAction.Done,
                    onSubmit = ::add,
                    modifier = Modifier.width(320.dp).focusRequester(fieldFocus),
                    background = Kara.Background,
                    shape = RoundedCornerShape(12.dp),
                    horizontalPadding = 16.dp,
                )
                error?.let { Text(it, color = Kara.Pink, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp)) }

                Spacer(Modifier.height(18.dp))
                if (terms.isEmpty()) {
                    Text("No blocked words yet.", color = Kara.TextDim, fontSize = 15.sp)
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState()).padding(4.dp),
                    ) {
                        terms.forEach { term -> FocusPill("$term  ✕", selected = false) { removing = term } }
                    }
                }

                Spacer(Modifier.height(22.dp))
                FocusPill("Done", selected = true) { onClose(changed) }
            }
        }
    }
}
