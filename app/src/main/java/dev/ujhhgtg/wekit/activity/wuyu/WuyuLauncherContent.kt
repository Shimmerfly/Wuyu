package dev.ujhhgtg.wekit.activity.wuyu

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Chevron_right
import com.composables.icons.materialsymbols.outlined.Info
import com.composables.icons.materialsymbols.outlined.More_vert
import com.composables.icons.materialsymbols.outlined.Settings
import com.composables.icons.materialsymbols.outlined.Tune
import dev.ujhhgtg.wekit.BuildConfig
import dev.ujhhgtg.wekit.activity.settings.wuyu.WuyuAnnouncement
import dev.ujhhgtg.wekit.activity.settings.wuyu.wuyuColors
import dev.ujhhgtg.wekit.ui.utils.theme.WuyuGlassScene
import dev.ujhhgtg.wekit.ui.utils.theme.wuyuGlass

@Composable
fun WuyuLauncherContent(
    launcherIconEnabled: Boolean,
    onToggleLauncherIcon: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onOpenSettings: () -> Unit,
    onUpdateDex: () -> Unit,
) {
    val colors = wuyuColors()
    var menuOpen by remember { mutableStateOf(false) }
    WuyuGlassScene {
        Column(
            modifier = Modifier.fillMaxSize().background(Color.Transparent).statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().height(56.dp)
                    .wuyuGlass(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp))
                    .padding(start = 20.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "遥遥领先",
                    modifier = Modifier.weight(1f),
                    color = colors.text,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(MaterialSymbols.Outlined.More_vert, contentDescription = "更多", tint = colors.text)
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(if (launcherIconEnabled) "隐藏桌面图标" else "显示桌面图标") },
                            onClick = {
                                menuOpen = false
                                onToggleLauncherIcon()
                            },
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.fillMaxSize().navigationBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Column(
                    modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().wuyuGlass(RoundedCornerShape(32.dp))
                            .padding(horizontal = 24.dp, vertical = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            modifier = Modifier.size(54.dp)
                                .background(
                                    Brush.linearGradient(listOf(colors.accent.copy(alpha = 0.92f), colors.accent.copy(alpha = 0.48f))),
                                    CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("W", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("遥遥领先", color = colors.text, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "WeChat · ${BuildConfig.VERSION_NAME}",
                                color = colors.secondary,
                                fontSize = 13.sp,
                            )
                        }
                        Text(
                            "把常用增强功能与外观设置收进一个清爽的控制台。",
                            color = colors.secondary,
                            fontSize = 14.sp,
                            lineHeight = 21.sp,
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        WuyuLauncherAction(
                            title = "进入设置",
                            subtitle = "功能、主题与液态玻璃外观",
                            icon = MaterialSymbols.Outlined.Settings,
                            onClick = onOpenSettings,
                        )
                        WuyuLauncherAction(
                            title = "微信应用信息",
                            subtitle = "管理微信应用与系统权限",
                            icon = MaterialSymbols.Outlined.Info,
                            onClick = onOpenAppInfo,
                        )
                        WuyuLauncherAction(
                            title = "Wuyu 自研解析",
                            subtitle = "检查本机 Dex 解析并查看进度",
                            icon = MaterialSymbols.Outlined.Tune,
                            onClick = onUpdateDex,
                        )
                    }

                    Column(
                        modifier = Modifier.fillMaxWidth().wuyuGlass(RoundedCornerShape(24.dp))
                            .padding(horizontal = 18.dp, vertical = 15.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text("最新公告", color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            WuyuAnnouncement.CONTENT,
                            color = colors.secondary,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WuyuLauncherAction(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    val colors = wuyuColors()
    Row(
        modifier = Modifier.fillMaxWidth().wuyuGlass(RoundedCornerShape(22.dp))
            .clickable(onClick = onClick).padding(horizontal = 17.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        Box(
            modifier = Modifier.size(42.dp).background(colors.accent.copy(alpha = 0.12f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = colors.accent, modifier = Modifier.size(21.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = colors.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(MaterialSymbols.Outlined.Chevron_right, contentDescription = null, tint = colors.secondary)
    }
}
