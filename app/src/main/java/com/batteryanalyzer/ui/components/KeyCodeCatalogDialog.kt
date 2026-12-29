package com.batteryanalyzer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.batteryanalyzer.keymap.KeyMappingManager
import com.batteryanalyzer.LocalAppColors

/**
 * 运行时完整 KeyEvent 常量表（可搜索点选）。
 * 数据源为 KeyMappingManager.getAllRuntimeKeyCodeOptions()，
 * 由设备 framework.jar 反射生成，包含全部 OEM 扩展键码。
 */
@Composable
fun KeyCodeCatalogDialog(
    options: List<KeyMappingManager.KeyCodeOption>,
    onSelect: (KeyMappingManager.KeyCodeOption) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalAppColors.current
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, options) {
        val q = query.trim()
        if (q.isEmpty()) options else options.filter {
            it.code.toString().contains(q) ||
                it.label.contains(q, ignoreCase = true) ||
                it.description.contains(q, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                "完整 KeyEvent 常量表（${filtered.size}/${options.size}）",
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            )
        },
        text = {
            Column {
                Text(
                    "来自本机 framework.jar 运行时反射，仅 Android KeyEvent 命名空间（不含 evdev/HID 码）。",
                    fontSize = 11.sp,
                    color = colors.textSecondary
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("搜索键值、常量名或中文说明") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    items(filtered, key = { it.code }) { opt ->
                        TextButton(
                            onClick = { onSelect(opt); onDismiss() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "${opt.code}",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    modifier = Modifier.width(52.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(opt.label, fontSize = 13.sp, color = colors.textPrimary)
                                    Text(
                                        opt.description,
                                        fontSize = 11.sp,
                                        color = colors.textSecondary,
                                        maxLines = 2
                                    )
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}
