package io.extend.android.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.extend.android.core.protocol.EndpointParser
import io.extend.android.core.protocol.PairingCode
import io.extend.android.core.protocol.PairingQrPayload
import io.extend.android.ui.theme.ExtendTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManualConnectSheet(
    initialAddress: String,
    onConnect: (PairingQrPayload) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = ExtendTheme.palette
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var address by remember(initialAddress) { mutableStateOf(initialAddress) }
    var code by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val normalizedCount = remember(code) { PairingCode.normalize(code).length }

    fun submit() {
        val result = EndpointParser.parseManualInput(address, code)
        result.onSuccess { payload ->
            errorMessage = null
            onConnect(payload)
        }.onFailure { err ->
            errorMessage = err.message ?: "Проверьте адрес и код сопряжения"
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surface,
        contentColor = palette.inkPrimary,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Ручное подключение",
                    style = MaterialTheme.typography.headlineSmall,
                    color = palette.inkPrimary,
                )
                Text(
                    text = "Введите локальный IP-адрес и одноразовый 20-символьный код из окна Extend на ПК.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.inkSecondary,
                )
            }

            val fieldColors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = palette.inkPrimary,
                unfocusedBorderColor = palette.borderStrong,
                focusedTextColor = palette.inkPrimary,
                unfocusedTextColor = palette.inkPrimary,
                focusedContainerColor = palette.background,
                unfocusedContainerColor = palette.background,
                cursorColor = palette.inkPrimary,
                focusedLabelColor = palette.inkPrimary,
                unfocusedLabelColor = palette.inkSecondary,
            )

            OutlinedTextField(
                value = address,
                onValueChange = {
                    address = it
                    errorMessage = null
                },
                label = { Text("IP-адрес и порт") },
                placeholder = { Text("192.168.1.42:8787", color = palette.inkMuted) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    fontFamily = FontFamily.Monospace,
                    fontFeatureSettings = "tnum",
                ),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Next,
                    autoCorrectEnabled = false,
                ),
                colors = fieldColors,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = code,
                onValueChange = { next ->
                    val filtered = next.uppercase().take(32)
                    code = filtered
                    errorMessage = null
                },
                label = { Text("Код сопряжения ($normalizedCount / ${PairingCode.LENGTH})") },
                placeholder = { Text("XXXX XXXX XXXX XXXX XXXX", color = palette.inkMuted) },
                singleLine = true,
                supportingText = {
                    Text(
                        text = "Пробелы и дефисы можно не вводить. Одноразовый код не сохраняется.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.inkMuted,
                    )
                },
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    fontFamily = FontFamily.Monospace,
                    fontFeatureSettings = "tnum",
                ),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.Done,
                    autoCorrectEnabled = false,
                ),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                colors = fieldColors,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            AnimatedVisibility(visible = errorMessage != null) {
                Surface(
                    color = palette.dangerSurface,
                    contentColor = palette.dangerContent,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = errorMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, palette.borderStrong),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.inkPrimary),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                ) {
                    Text("Отмена")
                }

                Button(
                    onClick = ::submit,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accentFill,
                        contentColor = palette.accentContent,
                    ),
                    modifier = Modifier
                        .weight(1.4f)
                        .height(48.dp),
                ) {
                    Text("Подключиться")
                }
            }
        }
    }
}
