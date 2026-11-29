package com.tinnomore.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.tinnomore.data.remote.ApiSyncButton

/** Equal side widths keep the server action centered even with back/logout actions. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppTopBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    colors: TopAppBarColors = TopAppBarDefaults.topAppBarColors(),
    helpScreen: String = com.tinnomore.sprint3.LocalScreenHelp.current,
    syncAction: @Composable () -> Unit = { ApiSyncButton() }
) {
    val largeText=LocalDensity.current.fontScale>=1.3f || androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp<420
    val dark=MaterialTheme.colorScheme.background==androidx.compose.ui.graphics.Color.Black
    Surface(modifier.fillMaxWidth().testTag("app_top_bar"),
        color=if(dark) MaterialTheme.colorScheme.background else colors.containerColor,
        contentColor=if(dark) MaterialTheme.colorScheme.onBackground else colors.titleContentColor) {
        Column(Modifier.windowInsetsPadding(TopAppBarDefaults.windowInsets)) {
        Row(Modifier
            .heightIn(min=64.dp).padding(horizontal=8.dp,vertical=4.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            Row(Modifier.weight(1f),verticalAlignment=Alignment.CenterVertically) {
                navigationIcon()
                if(!largeText) Box(Modifier.weight(1f).padding(horizontal=4.dp)) {
                    ProvideTextStyle(MaterialTheme.typography.titleMedium) { title() }
                }
            }
            Box(Modifier.size(48.dp),contentAlignment=Alignment.Center) { syncAction() }
            Row(Modifier.weight(1f),horizontalArrangement=Arrangement.End,
                verticalAlignment=Alignment.CenterVertically) {
                com.tinnomore.sprint3.HelpButton(helpScreen)
                actions()
            }
        }
        // Keep whole words readable instead of squeezing enlarged titles beside controls.
        if(largeText) Box(Modifier.fillMaxWidth().padding(start=16.dp,end=16.dp,bottom=12.dp)) {
            ProvideTextStyle(MaterialTheme.typography.titleMedium) { title() }
        }
        }
    }
}
