package io.github.rude56.poemstatus.ui.component.bottombar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import io.github.rude56.poemstatus.ui.component.rememberFloatingBarSurface
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.compose.dropUnlessResumed
import io.github.rude56.poemstatus.R
import io.github.rude56.poemstatus.ui.navigation3.LocalNavigator
import io.github.rude56.poemstatus.ui.navigation3.Route
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Add
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.rude56.poemstatus.ui.component.FloatingBottomBar
import io.github.rude56.poemstatus.ui.component.FloatingBottomBarItem
import io.github.rude56.poemstatus.ui.theme.LocalEnableFloatingBottomBar
import io.github.rude56.poemstatus.ui.theme.LocalEnableFloatingBottomBarBlur
import io.github.rude56.poemstatus.ui.util.BlurredBar
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.NavigationItem
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun BottomBarMiuix(
    blurBackdrop: LayerBackdrop?,
    backdrop: Backdrop,
    modifier: Modifier,
) {
    val mainState = LocalMainPagerState.current
    val enableFloatingBottomBar = LocalEnableFloatingBottomBar.current
    val enableFloatingBottomBarBlur = LocalEnableFloatingBottomBarBlur.current
    val items = BottomBarDestination.entries.map { destination ->
        NavigationItem(
            label = stringResource(destination.label),
            icon = destination.miuixIcon,
        )
    }

    if (!enableFloatingBottomBar) {
        BlurredBar(blurBackdrop) {
            NavigationBar(
                modifier = modifier,
                color = if (blurBackdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface,
                content = {
                    items.forEachIndexed { index, item ->
                        NavigationBarItem(
                            modifier = Modifier.weight(1f),
                            icon = item.icon,
                            label = item.label,
                            selected = mainState.selectedPage == index,
                            onClick = {
                                mainState.animateToPage(index)
                            },
                        )
                    }
                },
            )
        }
    } else {
        val navigator = LocalNavigator.current
        val surface = rememberFloatingBarSurface(enableFloatingBottomBarBlur)
        val showAdd = mainState.selectedPage == BottomBarDestination.Library.ordinal
        Row(
            modifier = modifier
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = 12.dp)
                .padding(bottom = 12.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())
                .widthIn(max = 320.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FloatingBottomBar(
                modifier = Modifier.weight(1f, fill = false),
                selectedIndex = { mainState.selectedPage },
                onSelected = { mainState.animateToPage(it) },
                backdrop = backdrop,
                tabsCount = items.size,
                surface = surface,
            ) {
                items.forEachIndexed { index, item ->
                    FloatingBottomBarItem(
                        onClick = {
                            mainState.animateToPage(index)
                        },
                        modifier = Modifier.defaultMinSize(minWidth = 76.dp),
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = item.label,
                            tint = MiuixTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = item.label,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            color = MiuixTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Visible,
                        )
                    }
                }
            }
            AnimatedVisibility(visible = showAdd) {
                val interaction = remember { MutableInteractionSource() }
                val pressed by interaction.collectIsPressedAsState()
                val press = animateFloatAsState(if (pressed) 1f else 0f, label = "addPress")
                Box(
                    modifier = Modifier.padding(start = 8.dp).size(64.dp)
                        .then(surface.layer(backdrop) { press.value }).clip(CircleShape)
                        .clickable(interactionSource = interaction, indication = null, enabled = showAdd, role = Role.Button,
                            onClick = dropUnlessResumed { navigator.push(Route.PoemEdit(null)) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(MiuixIcons.Add, stringResource(R.string.add_poem),
                        modifier = Modifier.size(24.dp), tint = MiuixTheme.colorScheme.onSurface)
                }
            }
        }
    }
}
