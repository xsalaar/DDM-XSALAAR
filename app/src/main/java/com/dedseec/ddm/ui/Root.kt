package com.dedseec.ddm.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dedseec.ddm.Constants
import com.dedseec.ddm.ui.theme.BarBg
import com.dedseec.ddm.ui.theme.Bg
import com.dedseec.ddm.ui.theme.Card
import com.dedseec.ddm.ui.theme.Lime
import com.dedseec.ddm.ui.theme.LineHi
import com.dedseec.ddm.ui.theme.TextHi
import com.dedseec.ddm.ui.theme.TextLo
import com.dedseec.ddm.ui.theme.TextMid

enum class Tab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Rounded.Home),
    FILES("Files", Icons.Rounded.Folder),
    BROWSER("Browser", Icons.Rounded.Public),
    TORRENTS("Torrents", Icons.Rounded.Hub),
    STATUS("Status", Icons.Rounded.Collections),
}

enum class Page { NONE, SETTINGS, ABOUT, PRIVACY, TOOLS, STATS, DUPLICATES, SECURITY }

@Composable
fun DdmRoot(vm: AppViewModel) {
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var page by rememberSaveable { mutableStateOf(Page.NONE) }
    var privacyBack by rememberSaveable { mutableStateOf(Page.NONE) }
    var securityBack by rememberSaveable { mutableStateOf(Page.NONE) }
    val settings by vm.settings.collectAsState()
    val askReview by vm.reviewPrompt.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    // Offers a newer release when GitHub has one. Draws nothing until there is something to offer.
    UpdateSheet()
    // Phones get a bottom bar; tablets, foldables and landscape get a side rail.
    val wide = LocalConfiguration.current.screenWidthDp >= 600

    LaunchedEffect(Unit) {
        vm.messages.collect { snackbar.showSnackbar(it) }
    }

    BackHandler(enabled = page != Page.NONE) {
        page = when (page) {
            Page.PRIVACY -> privacyBack
            Page.STATS, Page.DUPLICATES -> Page.SETTINGS
            Page.SECURITY -> securityBack
            else -> Page.NONE
        }
    }
    BackHandler(enabled = page == Page.NONE && tab != Tab.HOME && tab != Tab.BROWSER) { tab = Tab.HOME }

    val openPrivacy: (Page) -> Unit = { from ->
        privacyBack = from
        page = Page.PRIVACY
    }

    Scaffold(
        containerColor = Bg,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (page == Page.NONE && !wide) {
                NavigationBar(containerColor = BarBg) {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = tab == t,
                            onClick = { tab = t },
                            icon = { Icon(t.icon, contentDescription = null) },
                            label = { Text(t.label, fontSize = 11.sp, maxLines = 1) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Bg, selectedTextColor = Lime, indicatorColor = Lime,
                                unselectedIconColor = TextLo, unselectedTextColor = TextLo,
                            ),
                        )
                    }
                }
            }
        },
    ) { pad ->
        Row(Modifier.fillMaxSize().padding(pad)) {
            if (page == Page.NONE && wide) {
                NavigationRail(containerColor = BarBg, modifier = Modifier.fillMaxHeight()) {
                    Tab.entries.forEach { t ->
                        NavigationRailItem(
                            selected = tab == t,
                            onClick = { tab = t },
                            icon = { Icon(t.icon, contentDescription = null) },
                            label = { Text(t.label, fontSize = 11.sp) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = Bg, selectedTextColor = Lime, indicatorColor = Lime,
                                unselectedIconColor = TextLo, unselectedTextColor = TextLo,
                            ),
                        )
                    }
                }
            }
            // Content stays readable on big screens (max 840dp, centered); the browser uses the full width.
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                val inner = if (tab == Tab.BROWSER && page == Page.NONE) Modifier.fillMaxSize()
                else Modifier.fillMaxHeight().widthIn(max = 840.dp).fillMaxWidth()
                // One banner pinned under every screen (except the privacy policy): always on view, so it is
                // the steadiest earner. It takes no room at all when there is no ad to show.
                val pinned: com.dedseec.ddm.ads.Slot? = when {
                    page == Page.PRIVACY -> null
                    page != Page.NONE -> com.dedseec.ddm.ads.Slot.PAGE_BANNER
                    tab == Tab.HOME -> com.dedseec.ddm.ads.Slot.HOME_BANNER
                    tab == Tab.BROWSER -> com.dedseec.ddm.ads.Slot.BROWSER_BANNER
                    tab == Tab.STATUS -> com.dedseec.ddm.ads.Slot.STATUS_BANNER
                    else -> com.dedseec.ddm.ads.Slot.LIST_BANNER
                }
                androidx.compose.foundation.layout.Column(inner) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (page) {
                        Page.SETTINGS -> SettingsScreen(
                            vm, onBack = { page = Page.NONE }, onAbout = { page = Page.ABOUT }, onTools = { page = Page.TOOLS },
                            onStats = { page = Page.STATS }, onDuplicates = { page = Page.DUPLICATES },
                            onSecurity = { securityBack = Page.SETTINGS; page = Page.SECURITY },
                        )
                        Page.SECURITY -> SecurityScreen(vm, onBack = { page = securityBack })
                        Page.STATS -> StatsScreen(vm, onBack = { page = Page.SETTINGS })
                        Page.DUPLICATES -> DuplicatesScreen(vm, onBack = { page = Page.SETTINGS })
                        Page.ABOUT -> AboutScreen(onBack = { page = Page.NONE }, onPrivacy = { openPrivacy(Page.ABOUT) })
                        Page.PRIVACY -> PrivacyScreen(onBack = { page = privacyBack })
                        Page.TOOLS -> ToolsScreen(vm, onBack = { page = Page.NONE })
                        Page.NONE -> when (tab) {
                            Tab.HOME -> HomeScreen(
                                vm,
                                onSettings = { page = Page.SETTINGS },
                                onAbout = { page = Page.ABOUT },
                                onTools = { page = Page.TOOLS },
                                onTab = { tab = it },
                                onSecurity = { securityBack = Page.NONE; page = Page.SECURITY },
                            )
                            Tab.FILES -> DownloadsScreen(vm)
                            Tab.BROWSER -> BrowserScreen(vm)
                            Tab.TORRENTS -> TorrentsScreen(vm)
                            Tab.STATUS -> StatusScreen(vm)
                        }
                    }
                }
                if (pinned != null) {
                    androidx.compose.runtime.key(pinned) { com.dedseec.ddm.ads.AdSlot(pinned, labelled = false) }
                }
                }
            }
        }
    }

    // Now and then, moving between tabs and pages shows a full-screen ad a moment after the new screen
    // is up (Ads decides how often; never in the first seconds after launch).
    val navCtx = androidx.compose.ui.platform.LocalContext.current
    var navMoves by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(tab, page) {
        navMoves++
        if (navMoves > 1 && page != Page.PRIVACY) {
            com.dedseec.ddm.ads.AdThen.run(navCtx, com.dedseec.ddm.ads.Slot.NAVIGATION, delayMs = 900) {}
        }
    }

    FormatSheetHost(vm)

    // IDM-style popup for downloads started inside DDM (browser links, QR codes).
    val popupRequest by vm.popup.collectAsState()
    popupRequest?.let { req ->
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { vm.closePopup() },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(Modifier.padding(16.dp), contentAlignment = Alignment.Center) {
                DownloadPopupCard(
                    request = req,
                    onDone = { msg -> vm.closePopup(); vm.say(msg) },
                    onCancel = { vm.closePopup() },
                )
            }
        }
    }
    DetailsSheetHost(vm, onTools = {
        vm.showDetails(null)
        page = Page.TOOLS
    })

    if (!settings.acceptedPrivacy && page != Page.PRIVACY) {
        AlertDialog(
            onDismissRequest = {},
            containerColor = Card,
            title = { Text("Welcome to DDM", color = TextHi, fontWeight = FontWeight.ExtraBold) },
            text = {
                Column {
                    Text(
                        "DDM downloads files, videos, reels, statuses and torrents straight to your phone. " +
                            "It has no account and no tracking of what you download, and it's free, paid for by ads. " +
                            "Links you copy are only read on your device.",
                        color = TextMid,
                    )
                    Text(
                        "Only download content you have the right to save. Made by ${Constants.ORG_NAME}.",
                        color = TextLo, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { vm.updateSettings { it.copy(acceptedPrivacy = true) } },
                    colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Color.Black),
                ) { Text("Accept & continue", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { openPrivacy(Page.NONE) }) { Text("Privacy policy", color = Lime) }
            },
        )
    } else if (askReview && page == Page.NONE) {
        ReviewDialog(vm)
    }
}

@Composable
private fun ReviewDialog(vm: AppViewModel) {
    val ctx = LocalContext.current
    var stars by remember { mutableIntStateOf(0) }
    AlertDialog(
        onDismissRequest = { vm.reviewLater() },
        containerColor = Card,
        title = { Text("Enjoying DDM?", color = TextHi, fontWeight = FontWeight.ExtraBold) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Text("Tap a star to rate. It takes a second and helps us a lot.", color = TextMid)
                Row(Modifier.padding(top = 14.dp)) {
                    (1..5).forEach { i ->
                        Icon(
                            if (i <= stars) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                            contentDescription = "$i stars",
                            tint = if (i <= stars) Lime else LineHi,
                            modifier = Modifier.size(44.dp).clickable { stars = i },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = stars > 0,
                onClick = {
                    val url = vm.reviewRated(stars)
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                },
                colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Color.Black),
            ) { Text(if (stars in 1..3) "Send feedback" else "Rate DDM", fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { vm.reviewNever() }) { Text("Don't ask", color = TextLo) }
                TextButton(onClick = { vm.reviewLater() }) { Text("Later", color = TextMid) }
            }
        },
    )
}
