package app.ordernow.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.insert
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.foundation.text.input.then
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/** 글을 넣는 칸. 이름은 칸 위에 늘 보인다. [focus] 면 화면이 열리자마자 자판을 띄운다 */
@Composable
fun Entry(
    state: TextFieldState,
    label: String,
    kind: KeyboardType = KeyboardType.Text,
    fill: ContentType? = null,
    input: InputTransformation? = null,
    output: OutputTransformation? = null,
    focus: Boolean = false,
    onDone: () -> Unit,
) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (focus) requester.requestFocus() }
    Words(label, Name)
    BasicTextField(
        state,
        Modifier.fillMaxWidth().focusRequester(requester).semantics {
            contentDescription = label
            fill?.let { contentType = it }
        },
        inputTransformation = input,
        textStyle = Type(23f, 700, 1.25f).style(LocalTextScale.current).copy(color = Ink),
        keyboardOptions = KeyboardOptions(keyboardType = kind, imeAction = ImeAction.Done),
        onKeyboardAction = { onDone() },
        lineLimits = TextFieldLineLimits.SingleLine,
        cursorBrush = SolidColor(Act),
        outputTransformation = output,
        decorator = { field ->
            Box(
                Modifier.background(Color.White, RoundedCornerShape(16.dp)).border(2.dp, StrongEdge, RoundedCornerShape(16.dp)).heightIn(min = 64.dp)
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                Alignment.CenterStart,
            ) { field() }
        },
    )
}

/** 숫자만 [length] 자리까지 */
fun digits(length: Int) = InputTransformation.maxLengthReject(length).then(InputTransformation { if (asCharSequence().any { it !in '0'..'9' }) revertAllChanges() })

/** 010-1234-5678 */
val PhoneDashes = OutputTransformation {
    if (length > 3) insert(3, "-")
    if (length > 8) insert(8, "-")
}
