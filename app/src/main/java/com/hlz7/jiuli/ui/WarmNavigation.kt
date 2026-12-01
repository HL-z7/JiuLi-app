package com.hlz7.jiuli.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun WarmNavigation(selected: Page, choose: (Page) -> Unit, updateUnread: Boolean = false) {
    Surface(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), shadowElevation = 3.dp) {
        Row(Modifier.height(60.dp).padding(4.dp)) {
            Page.entries.forEach { page ->
                Surface(onClick = { choose(page) }, modifier = Modifier.weight(1f).fillMaxHeight(), shape = RoundedCornerShape(14.dp),
                    color = if (selected == page) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        NavigationGlyph(page, updateUnread, tint = if (selected == page) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(page.title, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
internal fun NavigationGlyph(page: Page, updateUnread: Boolean, tint: androidx.compose.ui.graphics.Color = LocalContentColor.current) {
    UpdateNavigationIcon(page.icon, page.title, page == Page.SETTINGS && updateUnread, tint, 21.dp)
}

@Composable
internal fun UpdateNavigationIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String?,
    unread: Boolean,
    tint: androidx.compose.ui.graphics.Color,
    size: androidx.compose.ui.unit.Dp,
) {
    Box(Modifier.size(size)) {
        Icon(icon, description, Modifier.fillMaxSize(), tint = tint)
        if (unread) UpdateDot(Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-4).dp))
    }
}
