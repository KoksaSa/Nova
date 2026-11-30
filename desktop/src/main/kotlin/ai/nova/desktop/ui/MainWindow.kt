package ai.nova.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.nova.desktop.DesktopContainer

/** Разделы — те же вкладки, что в нижней навигации на телефоне, и в том же порядке. */
enum class Section(val title: String, val icon: ImageVector) {
    HOME("Нова", Icons.Outlined.GraphicEq),
    RECORDS("Записи", Icons.AutoMirrored.Outlined.StickyNote2),
    PLANS("Планы", Icons.Outlined.Event),
    EXPENSES("Расходы", Icons.Outlined.Payments),
    SETTINGS("Настройки", Icons.Outlined.Settings),
}

@Composable
fun MainWindow(c: DesktopContainer, systemDark: Boolean, section: Section, onSection: (Section) -> Unit) {
    var settingsTarget by remember { mutableStateOf(SettingsSection.PROFILE) }
    // Разговор — вложенный экран главной, как на телефоне: нижней навигации в нём нет.
    var chatOpen by remember { mutableStateOf(false) }
    // Ctrl+1…5 и ярлыки трея переключают раздел — разговор при этом закрывается.
    LaunchedEffect(section) { chatOpen = false }
    fun openSettings(target: SettingsSection) {
        settingsTarget = target
        chatOpen = false
        onSection(Section.SETTINGS)
    }
    Box(Modifier.fillMaxSize()) {
        OrganicBackground(intensity = 0.55f)
        Column(Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = section to chatOpen,
                transitionSpec = {
                    val (_, toChat) = targetState
                    val (_, fromChat) = initialState
                    when {
                        toChat && !fromChat -> (slideInVertically(tween(280)) { it / 3 } + fadeIn(tween(220))) togetherWith fadeOut(tween(160))
                        !toChat && fromChat -> fadeIn(tween(220)) togetherWith (slideOutVertically(tween(240)) { it / 3 } + fadeOut(tween(180)))
                        else -> (fadeIn(tween(200)) + scaleIn(tween(240), initialScale = 0.98f)) togetherWith fadeOut(tween(120))
                    }
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
                label = "screens",
            ) { (s, chat) ->
                if (chat) {
                    ChatScreen(c, onBack = { chatOpen = false }, openSettings = { openSettings(SettingsSection.AI) })
                } else when (s) {
                    Section.HOME -> HomeScreen(c, onOpenChat = { chatOpen = true }, openSettings = { openSettings(it) })
                    Section.RECORDS -> RecordsScreen(c)
                    Section.PLANS -> PlansScreen(c)
                    Section.EXPENSES -> MoneyScreen(c)
                    Section.SETTINGS -> SettingsScreen(c, settingsTarget)
                }
            }
            AnimatedVisibility(!chatOpen, enter = fadeIn(tween(160)), exit = fadeOut(tween(120))) {
                BottomBar(section) { tab ->
                    chatOpen = false
                    onSection(tab)
                }
            }
        }
    }
}

/**
 * Нижняя навигация один в один как на телефоне: активный раздел — цветом и короткой чертой,
 * без «таблетки» вокруг значка.
 */
@Composable
private fun BottomBar(current: Section, onSelect: (Section) -> Unit) {
    val p = palette
    Column(Modifier.fillMaxWidth().background(organicPanel(0.94f))) {
        Box(Modifier.fillMaxWidth().height(0.6.dp).background(p.outline))
        Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
            Section.entries.forEach { tab ->
                val selected = current == tab
                val src = remember { MutableInteractionSource() }
                val hovered by src.collectIsHoveredAsState()
                val tint = if (selected) p.accent else p.muted
                Column(
                    Modifier.weight(1f).fillMaxHeight()
                        .background(if (hovered && !selected) p.surfaceHigh.copy(alpha = 0.45f) else Color.Transparent)
                        .hoverable(src).clickable { onSelect(tab) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(tab.icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
                    Text(
                        tab.title,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, letterSpacing = 0.1.sp),
                        color = tint,
                        maxLines = 1,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Box(
                        Modifier.padding(top = 3.dp).size(width = 14.dp, height = 2.dp).clip(CircleShape)
                            .background(if (selected) p.accent else Color.Transparent),
                    )
                }
            }
        }
    }
}
