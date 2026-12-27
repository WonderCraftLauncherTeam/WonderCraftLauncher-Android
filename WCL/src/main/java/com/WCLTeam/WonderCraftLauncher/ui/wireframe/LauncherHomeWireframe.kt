package com.WCLTeam.WonderCraftLauncher.ui.wireframe

import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 草图配色：白底 + 亮黄描边 / 黄白渐变 + 金色字 */
private val BrightYellow = Color(0xFFFFFF00)
private val PaleYellow = Color(0xFFFFF59D)
private val SoftYellow = Color(0xFFFFFDE7)
private val GoldText = Color(0xFFC9A227)
private val White = Color(0xFFFFFFFF)
private val BorderWidth = 2.dp

private val YellowWhiteGradient = Brush.verticalGradient(listOf(BrightYellow, White))
private val PaleYellowWhiteGradient = Brush.verticalGradient(listOf(PaleYellow, White))
private val ContentGradient = Brush.verticalGradient(
    listOf(PaleYellow.copy(alpha = 0.45f), White),
)

private const val TAG = "WclWireframe"

enum class HomeTab(val label: String) {
    Launch("启动游戏"),
    Versions("版本选择"),
    Renderer("渲染器"),
}

/**
 * 主屏线框占位（严格按草图五区划分，不含草图以外的模块）。
 * 注：验收路径 WireframePreviewActivity 已改用纯 View 布局（冷启动更快）；
 * 本 Compose 实现仅作对照保留，不再被 Activity 引用。
 * 点击：Tab 可切换高亮；下载 / 添加账户 / 设置仅触发 Toast 与日志。
 * 不接入业务逻辑，不接入 launcher-core。
 */
@Composable
fun LauncherHomeWireframe(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var selectedTab by remember { mutableStateOf(HomeTab.Versions) }

    fun wireframeTap(label: String) {
        Log.i(TAG, "wireframe tap: $label")
        Toast.makeText(context, "线框占位：$label", Toast.LENGTH_SHORT).show()
    }

    Row(
        modifier = modifier
            .fillMaxSize()
            .background(White)
            .padding(10.dp),
    ) {
        Column(
            modifier = Modifier
                .weight(0.58f)
                .fillMaxHeight()
                .padding(end = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AccountBar(onClick = { wireframeTap("添加账户") })
            TabRow(selected = selectedTab, onSelect = { selectedTab = it })
            SettingsPanel(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                onClick = { wireframeTap("设置") },
            )
        }

        Box(
            modifier = Modifier
                .width(2.dp)
                .fillMaxHeight()
                .background(BrightYellow),
        )

        Column(
            modifier = Modifier
                .weight(0.42f)
                .fillMaxHeight()
                .padding(start = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            DownloadButton(
                modifier = Modifier.fillMaxWidth(),
                onClick = { wireframeTap("下载") },
            )
            ContentPlaceholder(
                tab = selectedTab,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun AccountBar(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .border(BorderWidth, BrightYellow, RectangleShape)
            .background(White)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .border(BorderWidth, BrightYellow, RectangleShape)
                .background(SoftYellow),
        )
        Spacer(Modifier.width(12.dp))
        GoldLabel(text = "添加账户", fontSizeSp = 22)
    }
}

@Composable
private fun TabRow(
    selected: HomeTab,
    onSelect: (HomeTab) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        HomeTab.entries.forEach { tab ->
            val active = tab == selected
            val bgModifier = if (active) {
                Modifier.background(BrightYellow)
            } else {
                Modifier.background(PaleYellowWhiteGradient)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .border(BorderWidth, BrightYellow, RectangleShape)
                    .then(bgModifier)
                    .clickable { onSelect(tab) },
                contentAlignment = Alignment.Center,
            ) {
                GoldLabel(text = tab.label, fontSizeSp = 16)
            }
        }
    }
}

@Composable
private fun SettingsPanel(
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .border(BorderWidth, BrightYellow, RectangleShape)
            .background(White)
            .clickable(onClick = onClick)
            .padding(16.dp),
        contentAlignment = Alignment.TopStart,
    ) {
        GoldLabel(text = "设置", fontSizeSp = 28)
    }
}

@Composable
private fun DownloadButton(
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .height(72.dp)
            .border(BorderWidth, BrightYellow, RectangleShape)
            .background(YellowWhiteGradient)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        GoldLabel(text = "下载", fontSizeSp = 32)
    }
}

@Composable
private fun ContentPlaceholder(
    tab: HomeTab,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .border(BorderWidth, BrightYellow, RectangleShape)
            .background(ContentGradient),
        contentAlignment = Alignment.Center,
    ) {
        GoldLabel(
            text = tab.label,
            fontSizeSp = 20,
            align = TextAlign.Center,
        )
    }
}

@Composable
private fun GoldLabel(
    text: String,
    fontSizeSp: Int,
    align: TextAlign = TextAlign.Start,
) {
    Text(
        text = text,
        color = GoldText,
        fontSize = fontSizeSp.sp,
        fontWeight = FontWeight.SemiBold,
        fontFamily = FontFamily.Serif,
        textAlign = align,
    )
}
