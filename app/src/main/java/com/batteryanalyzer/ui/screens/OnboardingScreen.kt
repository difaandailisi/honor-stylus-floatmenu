package com.batteryanalyzer.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.batteryanalyzer.LocalAppColors
import com.batteryanalyzer.ui.theme.ChargingGreen
import com.batteryanalyzer.ui.theme.DischargingOrange
import com.batteryanalyzer.ui.theme.PrimaryBlue
import com.batteryanalyzer.ui.theme.PrimaryBlueLight

private data class OnboardingPage(
    val icon: ImageVector,
    val eyebrow: String,
    val title: String,
    val body: String,
    val bullets: List<String>,
    val accent: Color
)

private val PAGES = listOf(
    OnboardingPage(
        icon = Icons.Default.BatteryFull,
        eyebrow = "第 1 页 · 它能做什么",
        title = "让手写笔与蓝牙电量，一目了然",
        body = "实时读取手写笔、耳机、手表等 BLE 设备的电量，并提供悬浮窗、桌面小组件、充放电分析与荣耀手写笔悬浮菜单能力。",
        bullets = listOf(
            "🔋 电量悬浮窗：长按关闭、轻触移动，名称自动去品牌",
            "⌨️ 键值映射：把键盘/手写笔按键映射成想要的动作",
            "✍️ 真笔手势：单击 / 双击笔身切换荣耀悬浮菜单"
        ),
        accent = PrimaryBlue
    ),
    OnboardingPage(
        icon = Icons.Default.Security,
        eyebrow = "第 2 页 · 双层保护（最重要）",
        title = "两个授权 + 一个总开关，缺一不生效",
        body = "为了让按键拦截与底层监听可靠工作，本应用采用双层保护。首次使用请到「设置 → 权限与注入状态」逐项开启，页面会实时显示每项状态。",
        bullets = listOf(
            "第一层 · 无障碍服务：负责按键拦截与动作分发（把指定键替换为另一键值）",
            "第二层 · Shizuku 授权：负责底层 evdev 监听与系统设置写入",
            "最后一步 · 设置 → 控制中心 → 打开「键值映射」总开关"
        ),
        accent = DischargingOrange
    ),
    OnboardingPage(
        icon = Icons.Default.Brush,
        eyebrow = "第 3 页 · 真笔手势开关",
        title = "在「华为手写笔模拟」里开启",
        body = "页面中的「真笔键值开关悬浮菜单」独立于 A/B/C 模式，离开页面也不会自动关闭。开启后可选双击或单击笔身触发。",
        bullets = listOf(
            "双击：系统独立键 evdev 240，最稳定（默认推荐）",
            "单击 / 长按：笔身键 evdev 331，按时长与确认窗口区分",
            "仅在检测到真笔连接且 Shizuku 已授权时才会触发"
        ),
        accent = ChargingGreen
    ),
    OnboardingPage(
        icon = Icons.Default.Settings,
        eyebrow = "第 4 页 · 保持后台稳定",
        title = "允许后台运行，通知不中断",
        body = "Android 会限制后台耗电。建议在「设置」底部按提示关闭电池优化、允许自启动，并将本应用锁定到后台。随时可回到设置重新查看本引导。",
        bullets = listOf(
            "关闭电池优化：后台实时监控最关键的一项",
            "允许自启动 / 关联启动：开机与蓝牙重连更稳定",
            "首次使用：先到「扫描设备」连接手写笔即可看到电量"
        ),
        accent = PrimaryBlueLight
    )
)

/**
 * 首次打开一次性学习引导：讲清双层保护与关键开关入口。
 * 仅在 PreferencesManager.onboardingCompleted == false 时自动显示，完成后不再自动弹出。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingScreen(
    onFinish: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val colors = LocalAppColors.current
    var pageIndex by remember { mutableIntStateOf(0) }
    val page = PAGES[pageIndex]
    val isLast = pageIndex == PAGES.lastIndex

    Scaffold(
        containerColor = colors.background,
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (pageIndex > 0) {
                        OutlinedButton(
                            onClick = { pageIndex-- },
                            modifier = Modifier.weight(1f)
                        ) { Text("上一页", fontSize = 13.sp) }
                    }
                    Button(
                        onClick = {
                            if (isLast) onFinish()
                            else pageIndex++
                        },
                        modifier = Modifier.weight(1.4f),
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue)
                    ) {
                        Text(if (isLast) "开始使用" else "下一步", fontSize = 13.sp)
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onFinish) {
                        Text("跳过引导", fontSize = 11.sp, color = colors.textSecondary)
                    }
                    if (pageIndex == 1) {
                        TextButton(onClick = onOpenSettings) {
                            Text("直接去设置授权 →", fontSize = 11.sp, color = PrimaryBlue)
                        }
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .statusBarsPadding()
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PAGES.indices.forEach { i ->
                    Box(
                        modifier = Modifier
                            .size(width = if (i == pageIndex) 28.dp else 8.dp, height = 8.dp)
                            .background(
                                color = if (i == pageIndex) PrimaryBlue else colors.textSecondary.copy(alpha = 0.3f),
                                shape = CircleShape
                            )
                    )
                }
            }

            AnimatedContent(
                targetState = pageIndex,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "onboarding-page"
            ) { idx ->
                val current = PAGES[idx]
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Spacer(modifier = Modifier.height(40.dp))
                    Box(
                        modifier = Modifier
                            .size(96.dp)
                            .background(current.accent.copy(alpha = 0.12f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            current.icon,
                            contentDescription = null,
                            tint = current.accent,
                            modifier = Modifier.size(48.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                    Text(
                        current.eyebrow,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = current.accent,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        current.title,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        textAlign = TextAlign.Center,
                        lineHeight = 29.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        current.body,
                        fontSize = 13.sp,
                        color = colors.textSecondary,
                        lineHeight = 20.sp,
                        textAlign = TextAlign.Start
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    current.bullets.forEach { text ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = colors.card),
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Box(
                                    modifier = Modifier
                                        .padding(top = 6.dp)
                                        .size(8.dp)
                                        .background(current.accent, CircleShape)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text,
                                    fontSize = 12.sp,
                                    color = colors.textPrimary,
                                    lineHeight = 18.sp,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
