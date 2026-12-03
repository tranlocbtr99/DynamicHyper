package com.ltm.dynamichyper.ui.screens

import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.ltm.dynamichyper.data.PreferencesManager
import com.ltm.dynamichyper.ui.components.DashboardTab
import com.ltm.dynamichyper.ui.liquid.LiquidGlassDock
import com.ltm.dynamichyper.ui.liquid.LiquidShaderBackground
import com.ltm.dynamichyper.ui.liquid.LiquidSprings
import com.ltm.dynamichyper.ui.screens.dashboard.AppsTabScreen
import com.ltm.dynamichyper.ui.screens.dashboard.HomeTabScreen
import com.ltm.dynamichyper.ui.screens.dashboard.IslandsTabScreen
import com.ltm.dynamichyper.ui.theme.DarkBackground
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

@Composable
fun DashboardScreen(
    prefs: PreferencesManager,
    hazeState: HazeState = remember { HazeState() }
) {
    var currentTab by remember { mutableStateOf(DashboardTab.OVERVIEW) }
    val tabs = remember { DashboardTab.entries }
    val pagerState = rememberPagerState(initialPage = tabs.indexOf(currentTab)) { tabs.size }
    LaunchedEffect(currentTab) {
        val targetPage = tabs.indexOf(currentTab)
        if (targetPage >= 0 && pagerState.currentPage != targetPage) {
            pagerState.animateScrollToPage(targetPage)
        }
    }
    var touchOrigin by remember { mutableStateOf(Offset.Unspecified) }
    var touchTriggerId by remember { mutableLongStateOf(0L) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val down = event.changes.firstOrNull { it.pressed && !it.previousPressed }
                        if (down != null) {
                            touchOrigin = down.position
                            touchTriggerId++
                        }
                    }
                }
            }
    ) {
        // Nền chất lỏng đại dương AGSL GPU — làm nguồn khúc xạ (hazeSource) cho mọi thẻ kính & Dock
        LiquidShaderBackground(
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(state = hazeState),
            touchOrigin = touchOrigin,
            touchTriggerId = touchTriggerId
        )

        // 3 Tab chính giữ nguyên trong HorizontalPager (không hủy cây Compose khi chuyển tab)
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = false,
            beyondViewportPageCount = 2,
            modifier = Modifier.fillMaxSize()
        ) { page ->
            when (tabs[page]) {
                DashboardTab.OVERVIEW -> HomeTabScreen(prefs = prefs, hazeState = hazeState)
                DashboardTab.FEATURES -> IslandsTabScreen(prefs = prefs, hazeState = hazeState)
                DashboardTab.APPS -> AppsTabScreen(prefs = prefs, hazeState = hazeState)
            }
        }

        // Thanh điều hướng đáy nổi Kính Lỏng trong mờ thật + giọt nước trượt đàn hồi
        LiquidGlassDock(
            currentTab = currentTab,
            onTabSelected = { currentTab = it },
            hazeState = hazeState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
        )
    }
}
