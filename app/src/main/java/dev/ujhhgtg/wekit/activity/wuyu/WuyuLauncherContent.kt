package dev.ujhhgtg.wekit.activity.wuyu

import dev.ujhhgtg.wekit.ui.utils.theme.WuyuGlassScene
import dev.ujhhgtg.wekit.ui.utils.theme.wuyuGlass
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Info
import com.composables.icons.materialsymbols.outlined.More_vert
import com.composables.icons.materialsymbols.outlined.Settings
import dev.ujhhgtg.wekit.activity.settings.wuyu.wuyuColors
import dev.ujhhgtg.wekit.activity.settings.wuyu.WuyuAnnouncement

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
        modifier = Modifier
            .fillMaxSize()
            .background(androidx.compose.ui.graphics.Color.Transparent)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .wuyuGlass(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp))
                .padding(start = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "遥遥领先",
                modifier = Modifier.weight(1f),
                color = colors.text,
                fontSize = 20.sp,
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
        HorizontalDivider(color = colors.line)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .navigationBarsPadding(),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(min = 220.dp, max = 300.dp)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = onOpenAppInfo,
                    modifier = Modifier.fillMaxWidth().wuyuGlass(RoundedCornerShape(22.dp)),
                    shape = RoundedCornerShape(22.dp),
                    border = BorderStroke(1.dp, colors.line),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = androidx.compose.ui.graphics.Color.Transparent,
                        contentColor = colors.text,
                    ),
                ) {
                    Icon(MaterialSymbols.Outlined.Info, contentDescription = null)
                    Text("微信应用信息", modifier = Modifier.padding(start = 8.dp))
                }
                OutlinedButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.fillMaxWidth().wuyuGlass(RoundedCornerShape(22.dp)),
                    shape = RoundedCornerShape(22.dp),
                    border = BorderStroke(1.dp, colors.line),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = androidx.compose.ui.graphics.Color.Transparent,
                        contentColor = colors.text,
                    ),
                ) {
                    Icon(MaterialSymbols.Outlined.Settings, contentDescription = null)
                    Text("进入设置", modifier = Modifier.padding(start = 8.dp))
                }
                OutlinedButton(
                    onClick = onUpdateDex,
                    modifier = Modifier.fillMaxWidth().wuyuGlass(RoundedCornerShape(22.dp)),
                    shape = RoundedCornerShape(22.dp),
                    border = BorderStroke(1.dp, colors.line),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = androidx.compose.ui.graphics.Color.Transparent,
                        contentColor = colors.text,
                    ),
                ) {
                    Text("Wuyu自研解析")
                }
                Text(
                    text = WuyuAnnouncement.CONTENT,
                    modifier = Modifier
                        .fillMaxWidth()
                        .wuyuGlass(RoundedCornerShape(22.dp))
                        .padding(12.dp),
                    color = colors.text,
                    fontSize = 13.sp,
                )
            }
        }
    }
}
}
