package pub.mkm.denoise

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

/** The sizes that a terminal's letters can have, in sp. */
val TEXT_SIZES = 6f..30f

/** The size that [text] says, with a point or a comma, or null when it isn't one of [TEXT_SIZES]. */
internal fun parseSize(text: String): Float? = text.trim().replace(',', '.').toFloatOrNull()?.takeIf { it in TEXT_SIZES }

/** With as many decimals as it needs, and at most two. */
internal fun sizeText(size: Float): String = "%.2f".format(Locale.ROOT, size).trimEnd('0').trimEnd('.')

/**
 * Chooses the size of the letters in terminals, their font, and how thick and wide they are. It floats over the top of the screen, so that
 * the terminal under it shows each change. With [sample] it brings its own text, for when no
 * terminal is on screen. [pick] lets the user pick a font file.
 */
@Composable
fun TextPanel(model: Model, sample: Boolean, modifier: Modifier, pick: () -> Unit, done: () -> Unit) {
    BackHandler(onBack = done)
    val size = model.font
    val choose = model::chooseFont
    // What is in the box while it is being typed. It may not be a size yet.
    var typed by remember { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), RoundedCornerShape(16.dp), colors.surfaceContainerHigh,
        shadowElevation = 6.dp, border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp)) {
            Row(Modifier.heightIn(min = 48.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text("A", Modifier.clearAndSetSemantics { }, fontSize = 13.sp)
                // Half a size at a time. The box takes anything between.
                Slider(
                    size,
                    {
                        typed = null
                        choose((it * 2).roundToInt() / 2f)
                    },
                    Modifier.weight(1f).semantics { contentDescription = "Text size" },
                    valueRange = TEXT_SIZES,
                )
                Text("A", Modifier.clearAndSetSemantics { }, fontSize = 26.sp)
                val text = typed ?: sizeText(size)
                BasicTextField(
                    value = text,
                    onValueChange = {
                        typed = it
                        parseSize(it)?.let(choose)
                    },
                    modifier = Modifier.width(60.dp)
                        .border(1.dp, if (parseSize(text) == null) colors.error else colors.outline, RoundedCornerShape(8.dp))
                        .padding(8.dp)
                        .onFocusChanged { if (!it.isFocused) typed = null }
                        .semantics { contentDescription = "Text size, from 6 to 30" },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface, textAlign = TextAlign.Center),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                    singleLine = true,
                    cursorBrush = SolidColor(colors.primary),
                )
                TextButton({
                    focus.clearFocus()
                    done()
                }) { Text("Done") }
            }
            val look = model.face.look
            LookRow("Weight", look.weight, model.face.weights, 25, "") { model.chooseLook(look.copy(weight = it)) }
            LookRow("Width", look.width, model.face.widths, 5, "%") { model.chooseLook(look.copy(width = it)) }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(end = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                for (face in listOf(model.faces.default) + model.faces.bundled + listOfNotNull(model.ownFace)) FilterChip(
                    face.id == model.face.id, { model.chooseFace(face) }, { Text(face.label, fontFamily = remember(face) { FontFamily(face.regular) }, maxLines = 1) },
                )
                AssistChip(pick, { Text(if (model.ownFace == null) "Font file…" else "Another file…") })
            }
            if (model.faceProblem.isNotEmpty()) Text(
                model.faceProblem, Modifier.padding(end = 12.dp, bottom = 12.dp), color = colors.error, style = MaterialTheme.typography.bodySmall,
            )
            // Without ligatures, as in the terminal, which draws each cell by itself.
            if (sample) Text(
                SAMPLE, Modifier.padding(end = 12.dp, bottom = 12.dp), fontFamily = remember(model.face) { FontFamily(model.face.regular) }, fontSize = size.sp, lineHeight = (size * 1.2f).sp,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "'liga' 0, 'calt' 0", textGeometricTransform = TextGeometricTransform(scaleX = model.face.scale)),
            )
        }
    }
}

/** A slider for one number of the font's look. It stays, turned off, when the font has no [range], so that nothing moves. */
@Composable
private fun LookRow(name: String, value: Int, range: IntRange?, step: Int, unit: String, choose: (Int) -> Unit) {
    val color = MaterialTheme.colorScheme.run { if (range == null) onSurfaceVariant else onSurface }
    Row(Modifier.padding(end = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(name, Modifier.width(56.dp).clearAndSetSemantics { }, color, maxLines = 1, style = MaterialTheme.typography.bodyMedium)
        Slider(
            value.toFloat(), { choose((it / step).roundToInt() * step) },
            Modifier.weight(1f).semantics { contentDescription = name }, enabled = range != null,
            valueRange = (range ?: 0..2 * value).let { it.first.toFloat()..it.last.toFloat() },
        )
        Text(if (range == null) "Fixed" else "$value$unit", Modifier.width(48.dp), color, textAlign = TextAlign.End, maxLines = 1, style = MaterialTheme.typography.bodyMedium)
    }
}

private const val SAMPLE = "$ git status\nOn branch main\nnothing to commit, working tree clean\n0O 1lI {} [] () => != # ~"
