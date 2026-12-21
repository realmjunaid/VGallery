package com.vgallery.app.ui.settings

import androidx.compose.ui.graphics.RectangleShape
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.FastForward
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import com.vgallery.app.ui.theme.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import com.vgallery.app.ui.theme.Switch
import androidx.compose.material3.Text
import com.vgallery.app.ui.theme.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgallery.app.BuildConfig
import com.vgallery.app.data.gallery.AUTOPLAY_DEFAULT_SECONDS
import com.vgallery.app.data.gallery.AUTOPLAY_MAX_SECONDS
import com.vgallery.app.data.gallery.AUTOPLAY_MIN_SECONDS
import com.vgallery.app.data.preferences.VIDEO_SEEK_DEFAULT_SECONDS
import com.vgallery.app.data.preferences.VIDEO_SEEK_MAX_SECONDS
import com.vgallery.app.data.preferences.VIDEO_SEEK_MIN_SECONDS
import com.vgallery.app.data.preferences.VIDEO_SEEK_STEP_SECONDS
import com.vgallery.app.data.preferences.AccentChoice
import com.vgallery.app.data.preferences.ThemeMode
import com.vgallery.app.data.preferences.ThemeSettings
import com.vgallery.app.data.update.UPDATE_REPO
import com.vgallery.app.data.telegram.TelegramClient
import com.vgallery.app.data.telegram.formatDriveSize
import com.vgallery.app.ui.teldrive.TeleDriveScreen
import com.vgallery.app.ui.update.UpdateViewModel
import com.vgallery.app.ui.update.updateStateSummary
import com.vgallery.app.ui.theme.Black
import com.vgallery.app.ui.theme.Button
import com.vgallery.app.ui.theme.ErrorRed
import com.vgallery.app.ui.theme.LocalGalleryColors
import com.vgallery.app.ui.theme.Motion
import com.vgallery.app.ui.theme.OnAccent
import com.vgallery.app.ui.theme.SurfaceElevated
import com.vgallery.app.ui.theme.SurfaceVariant
import com.vgallery.app.ui.theme.TextDisabled
import com.vgallery.app.ui.theme.TextMuted
import com.vgallery.app.ui.theme.TextPrimary
import com.vgallery.app.ui.theme.TextSecondary
import com.vgallery.app.ui.theme.Violet400
import com.vgallery.app.ui.theme.Violet500
import com.vgallery.app.ui.theme.animateEntrance
import com.vgallery.app.ui.theme.galleryColors
import com.vgallery.app.ui.theme.motionEnter
import com.vgallery.app.ui.theme.motionExit
import com.vgallery.app.ui.theme.motionSpec
import com.vgallery.app.ui.theme.pressScale

/** Which About page Settings is currently showing. */
private enum class AboutPage { APP, DEVELOPER }

/** The public project: GitHub holds the releases the updater reads and the issue tracker. */
private const val SOURCE_REPO_URL = "https://github.com/" + UPDATE_REPO

/** The developer's own site, linked from About Developer. */
private const val DEVELOPER_WEBSITE_URL = "https://mjunaid.me"

/** Hands a link to whatever app handles it, and says so rather than crashing when nothing does. */
private fun openLink(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    runCatching { context.startActivity(intent) }.onFailure {
        Toast.makeText(context, "Nothing can open $url", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Settings: appearance, playback pace, the library's own switches, the updater and the app's About
 * pages. Everything tuned here is stored once and read back by the screens that use it — the
 * gallery draws with the grouping switch and the autoplay speed, and the theme repaints the app.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onTrashClick: () -> Unit = {},
    viewModel: UpdateViewModel = hiltViewModel(),
    themeViewModel: ThemeSettingsViewModel = hiltViewModel(),
    libraryViewModel: LibrarySettingsViewModel = hiltViewModel(),
    backupViewModel: BackupViewModel = hiltViewModel(),
) {
    val updateState by viewModel.state.collectAsStateWithLifecycle()
    val autoCheck by viewModel.autoCheckEnabled.collectAsStateWithLifecycle()
    val appearance by themeViewModel.theme.collectAsStateWithLifecycle()
    val groupSimilarFolders by libraryViewModel.groupSimilarFolders.collectAsStateWithLifecycle()
    val autoplaySeconds by libraryViewModel.autoplaySeconds.collectAsStateWithLifecycle()
    val videoSeekSkipSeconds by libraryViewModel.videoSeekSkipSeconds.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val json = backupViewModel.exportBackupJson()
                context.contentResolver.openOutputStream(uri)?.use { stream ->
                    stream.write(json.toByteArray(Charsets.UTF_8))
                } ?: error("Cannot write file")
                Toast.makeText(context, "Backup exported", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "Export failed", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val json = context.contentResolver.openInputStream(uri)?.use { stream ->
                    stream.bufferedReader(Charsets.UTF_8).readText()
                } ?: error("Cannot read file")
                val ok = backupViewModel.importBackupJson(json)
                val msg = if (ok) "Backup imported" else "Import failed"
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "Import failed", Toast.LENGTH_SHORT).show()
            }
        }
    }
    SettingsScreen(
        onBack = onBack,
        updateSummary = updateStateSummary(updateState, viewModel.currentVersionName),
        autoCheckEnabled = autoCheck,
        onCheckNow = viewModel::checkNow,
        onAutoCheckChange = viewModel::setAutoCheckEnabled,
        onOpenLink = { openLink(context, it) },
        appearance = appearance,
        onThemeModeChange = themeViewModel::setMode,
        onAccentChange = themeViewModel::setAccent,
        onAmoledChange = themeViewModel::setAmoledBlack,
        onTrashClick = onTrashClick,
        groupSimilarFolders = groupSimilarFolders,
        onGroupSimilarFoldersChange = libraryViewModel::setGroupSimilarFolders,
        autoplaySeconds = autoplaySeconds,
        onAutoplaySecondsChange = libraryViewModel::setAutoplaySeconds,
        videoSeekSkipSeconds = videoSeekSkipSeconds,
        onVideoSeekSkipSecondsChange = libraryViewModel::setVideoSeekSkipSeconds,
        onExportBackup = {
            exportLauncher.launch("vgallery-backup.json")
        },
        onImportBackup = {
            importLauncher.launch(arrayOf("application/json", "text/*", "*/*"))
        },
    )
}

/**
 * The screen itself, with everything hoisted: the Settings destination fills it from the updater,
 * the appearance store and the library store, and tests drive it with plain values.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    updateSummary: String,
    autoCheckEnabled: Boolean,
    onCheckNow: () -> Unit,
    onAutoCheckChange: (Boolean) -> Unit,
    onOpenLink: (String) -> Unit = {},
    appearance: ThemeSettings = ThemeSettings(),
    onThemeModeChange: (ThemeMode) -> Unit = {},
    onAccentChange: (AccentChoice) -> Unit = {},
    onAmoledChange: (Boolean) -> Unit = {},
    onTrashClick: () -> Unit = {},
    groupSimilarFolders: Boolean = false,
    onGroupSimilarFoldersChange: (Boolean) -> Unit = {},
    autoplaySeconds: Int = AUTOPLAY_DEFAULT_SECONDS,
    onAutoplaySecondsChange: (Int) -> Unit = {},
    videoSeekSkipSeconds: Int = VIDEO_SEEK_DEFAULT_SECONDS,
    onVideoSeekSkipSecondsChange: (Int) -> Unit = {},
    onExportBackup: () -> Unit = {},
    onImportBackup: () -> Unit = {},
) {
    var page by remember { mutableStateOf<AboutPage?>(null) }
    var teleDriveOpen by remember { mutableStateOf(false) }

    // Back inside an About page returns to Settings instead of leaving it.
    BackHandler(enabled = page != null) { page = null }
    BackHandler(enabled = teleDriveOpen) { teleDriveOpen = false }

    // TeleDrive is a full screen of its own, opened from the Telegram section.
    if (teleDriveOpen) {
        TeleDriveScreen(
            onBack = { teleDriveOpen = false },
            onOpenSettings = { teleDriveOpen = false },
        )
        return
    }

    Scaffold(
        containerColor = Black,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    // The title swaps with the page, so the name never lags behind it.
                    Crossfade(
                        targetState = page,
                        animationSpec = motionSpec(Motion.Fast),
                        label = "settingsTitle",
                    ) { current ->
                        Text(
                            text = when (current) {
                                null -> "Settings"
                                AboutPage.APP -> "About"
                                AboutPage.DEVELOPER -> "About Developer"
                            },
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { if (page == null) onBack() else page = null }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = if (page == null) "Back" else "Back to settings",
                            tint = TextPrimary
                        )
                    }
                },
                windowInsets = WindowInsets.statusBars,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            // Each page fades and lifts into place; keyed on the page, so it replays only
            // when the page actually changes, never on a preference refresh.
            key(page) {
                // A Column, not a Box: each page emits several sections, which a Box would
                // stack on top of one another.
                Column(Modifier.animateEntrance()) {
                    when (page) {
                        null -> SettingsMenu(
                            updateSummary = updateSummary,
                            autoCheckEnabled = autoCheckEnabled,
                            onCheckNow = onCheckNow,
                            onAutoCheckChange = onAutoCheckChange,
                            onOpen = { page = it },
                            appearance = appearance,
                            onThemeModeChange = onThemeModeChange,
                            onAccentChange = onAccentChange,
                            onAmoledChange = onAmoledChange,
                            onTrashClick = onTrashClick,
                            groupSimilarFolders = groupSimilarFolders,
                            onGroupSimilarFoldersChange = onGroupSimilarFoldersChange,
                            autoplaySeconds = autoplaySeconds,
                            onAutoplaySecondsChange = onAutoplaySecondsChange,
                            videoSeekSkipSeconds = videoSeekSkipSeconds,
                            onVideoSeekSkipSecondsChange = onVideoSeekSkipSecondsChange,
                            onExportBackup = onExportBackup,
                            onImportBackup = onImportBackup,
                            onOpenTeleDrive = { teleDriveOpen = true },
                        )
                        AboutPage.APP -> AboutAppPage()
                        AboutPage.DEVELOPER -> AboutDeveloperPage(onOpenLink = onOpenLink)
                    }
                }
            }

            Spacer(modifier = Modifier.height(32.dp))

            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "VGallery",
                        color = Violet500,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Text(
                        text = "v${versionWithAbi(BuildConfig.VERSION_NAME)}",
                        color = TextDisabled,
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(32.dp))
        }
    }
}

@Composable
private fun SettingsMenu(
    updateSummary: String,
    autoCheckEnabled: Boolean,
    onCheckNow: () -> Unit,
    onAutoCheckChange: (Boolean) -> Unit,
    onOpen: (AboutPage) -> Unit,
    appearance: ThemeSettings,
    onThemeModeChange: (ThemeMode) -> Unit,
    onAccentChange: (AccentChoice) -> Unit,
    onAmoledChange: (Boolean) -> Unit,
    onTrashClick: () -> Unit,
    groupSimilarFolders: Boolean,
    onGroupSimilarFoldersChange: (Boolean) -> Unit,
    autoplaySeconds: Int,
    onAutoplaySecondsChange: (Int) -> Unit,
    videoSeekSkipSeconds: Int,
    onVideoSeekSkipSecondsChange: (Int) -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onOpenTeleDrive: () -> Unit,
) {
    SettingsSectionHeader("Appearance")

    SettingsCard {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            SettingsRowTitle(
                icon = Icons.Outlined.Contrast,
                title = "Theme",
                subtitle = "Light, dark, or whatever your phone is set to"
            )
            Spacer(modifier = Modifier.height(12.dp))
            ThemeModeRow(selected = appearance.mode, onSelect = onThemeModeChange)
        }

        HorizontalDivider(color = SurfaceElevated, thickness = 0.5.dp)

        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            SettingsRowTitle(
                icon = Icons.Outlined.Palette,
                title = "Accent",
                subtitle = "Monochrome is VGallery's own look; System uses your wallpaper"
            )
            Spacer(modifier = Modifier.height(12.dp))
            AccentRow(selected = appearance.accent, onSelect = onAccentChange)
        }

        // Meaningless on a light background, so it is only offered where it does something.
        // It slides in/out with the mode instead of appearing between two frames.
        AnimatedVisibility(
            visible = appearance.mode != ThemeMode.LIGHT,
            enter = motionEnter(expandVertically = true),
            exit = motionExit(shrinkVertically = true),
        ) {
            Column {
                HorizontalDivider(color = SurfaceElevated, thickness = 0.5.dp)

                SettingsSwitchItem(
                    icon = Icons.Outlined.DarkMode,
                    title = "Pure black",
                    subtitle = "AMOLED: the darkest background the screen can draw",
                    checked = appearance.amoledBlack,
                    onCheckedChange = onAmoledChange
                )
            }
        }
    }

    SettingsSectionHeader("Playback")

    SettingsCard {
        SettingsStepperItem(
            icon = Icons.Filled.PlayArrow,
            title = "Autoplay speed",
            subtitle = "Seconds each photo stays before autoplay glides on. " +
                "A video always plays to its own end.",
            value = "${autoplaySeconds}s",
            canDecrease = autoplaySeconds > AUTOPLAY_MIN_SECONDS,
            canIncrease = autoplaySeconds < AUTOPLAY_MAX_SECONDS,
            decreaseContentDescription = "Faster autoplay",
            increaseContentDescription = "Slower autoplay",
            onDecrease = { onAutoplaySecondsChange(autoplaySeconds - 1) },
            onIncrease = { onAutoplaySecondsChange(autoplaySeconds + 1) },
        )

        HorizontalDivider(color = SurfaceElevated, thickness = 0.5.dp)

        SettingsStepperItem(
            icon = Icons.Outlined.FastForward,
            title = "Video skip",
            subtitle = "Side-swipe or double-tap left/right skips this many seconds",
            value = "${videoSeekSkipSeconds}s",
            canDecrease = videoSeekSkipSeconds > VIDEO_SEEK_MIN_SECONDS,
            canIncrease = videoSeekSkipSeconds < VIDEO_SEEK_MAX_SECONDS,
            decreaseContentDescription = "Shorter skip",
            increaseContentDescription = "Longer skip",
            onDecrease = {
                onVideoSeekSkipSecondsChange(videoSeekSkipSeconds - VIDEO_SEEK_STEP_SECONDS)
            },
            onIncrease = {
                onVideoSeekSkipSecondsChange(videoSeekSkipSeconds + VIDEO_SEEK_STEP_SECONDS)
            },
        )
    }

    SettingsSectionHeader("Library")

    SettingsCard {
        SettingsSwitchItem(
            icon = Icons.Outlined.Folder,
            title = "Group similar folders",
            subtitle = "Home: folders whose names match open under one heading",
            checked = groupSimilarFolders,
            onCheckedChange = onGroupSimilarFoldersChange
        )

        HorizontalDivider(color = SurfaceElevated, thickness = 0.5.dp)

        SettingsClickItem(
            icon = Icons.Outlined.Delete,
            title = "Trash",
            subtitle = "Deleted items, restorable for 30 days",
            onClick = onTrashClick
        )
    }

    TagFoldersSettingsSection()

    SettingsSectionHeader("Backup")

    SettingsCard {
        SettingsClickItem(
            icon = Icons.Outlined.Upload,
            title = "Export settings",
            subtitle = "Save theme, browser and library preferences to a JSON file",
            onClick = onExportBackup,
        )
        HorizontalDivider(color = SurfaceElevated, thickness = 0.5.dp)
        SettingsClickItem(
            icon = Icons.Outlined.Save,
            title = "Import settings",
            subtitle = "Restore from a previously exported backup file",
            onClick = onImportBackup,
        )
    }

    SettingsSectionHeader("Telegram")

    TelegramSettingsSection(onOpenTeleDrive = onOpenTeleDrive)

    SettingsSectionHeader("Updates")

    SettingsCard {
        SettingsClickItem(
            icon = Icons.Outlined.Update,
            title = "Check for updates",
            subtitle = updateSummary,
            onClick = onCheckNow
        )

        HorizontalDivider(color = SurfaceElevated, thickness = 0.5.dp)

        SettingsSwitchItem(
            icon = Icons.Outlined.Autorenew,
            title = "Automatic update check",
            subtitle = "Asks GitHub for a new release when the app opens",
            checked = autoCheckEnabled,
            onCheckedChange = onAutoCheckChange
        )
    }

    SettingsSectionHeader("About")

    SettingsCard {
        SettingsClickItem(
            icon = Icons.Outlined.PhotoLibrary,
            title = "About VGallery",
            subtitle = "Version, features and privacy",
            onClick = { onOpen(AboutPage.APP) }
        )

        HorizontalDivider(color = SurfaceElevated, thickness = 0.5.dp)

        SettingsClickItem(
            icon = Icons.Outlined.Person,
            title = "About Developer",
            subtitle = "Who makes VGallery",
            onClick = { onOpen(AboutPage.DEVELOPER) }
        )
    }
}

/** Icon + title + one-line explanation: the head of an Appearance row. */
@Composable
private fun SettingsRowTitle(icon: ImageVector, title: String, subtitle: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Violet400,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, fontSize = 14.sp, lineHeight = 18.sp, color = TextPrimary)
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = subtitle, fontSize = 11.sp, lineHeight = 15.sp, color = TextMuted)
        }
    }
}

private fun ThemeMode.label(): String = when (this) {
    ThemeMode.SYSTEM -> "System"
    ThemeMode.LIGHT -> "Light"
    ThemeMode.DARK -> "Dark"
}

private fun AccentChoice.label(): String = when (this) {
    AccentChoice.MONOCHROME -> "Monochrome"
    AccentChoice.VIOLET -> "Violet"
    AccentChoice.BLUE -> "Blue"
    AccentChoice.GREEN -> "Green"
    AccentChoice.AMBER -> "Amber"
    AccentChoice.PINK -> "Pink"
    AccentChoice.SYSTEM -> "System"
}

/** System / Light / Dark, as three equal pills: the chosen one is filled with the accent. */
@Composable
private fun ThemeModeRow(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ThemeMode.entries.forEach { mode ->
            val active = mode == selected
            val interactionSource = remember { MutableInteractionSource() }
            val background by animateColorAsState(
                targetValue = if (active) Violet500 else SurfaceElevated,
                animationSpec = motionSpec(Motion.Standard),
                label = "themeModeBackground",
            )
            val textColor by animateColorAsState(
                targetValue = if (active) OnAccent else TextSecondary,
                animationSpec = motionSpec(Motion.Standard),
                label = "themeModeText",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RectangleShape)
                    .pressScale(interactionSource, pressedScale = 0.97f)
                    .background(background)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                    ) { onSelect(mode) }
                    .semantics(mergeDescendants = true) {
                        contentDescription = "${mode.label()} theme"
                        this.selected = active
                    }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = mode.label(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = textColor,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                )
            }
        }
    }
}

/**
 * One dot per accent, each drawn in the colour it would actually use in this theme, so the choice
 * is visible before it is made.
 */
@Composable
private fun AccentRow(selected: AccentChoice, onSelect: (AccentChoice) -> Unit) {
    val dark = LocalGalleryColors.current.isDark
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AccentChoice.entries.forEach { choice ->
            val palette = galleryColors(dark = dark, amoled = true, accent = choice)
            val active = choice == selected
            val interactionSource = remember { MutableInteractionSource() }
            // The selected dot grows its ring and the tick pops in - colour alone is not
            // enough on a dot that is already the accent colour.
            val borderWidth by animateDpAsState(
                targetValue = if (active) 2.dp else 1.dp,
                animationSpec = motionSpec(Motion.Standard),
                label = "accentRingWidth",
            )
            val borderColor by animateColorAsState(
                targetValue = if (active) TextPrimary else TextDisabled,
                animationSpec = motionSpec(Motion.Standard),
                label = "accentRingColor",
            )
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .pressScale(interactionSource, pressedScale = 0.9f)
                    .clip(RectangleShape)
                    .background(palette.accent)
                    .border(
                        width = borderWidth,
                        color = borderColor,
                        shape = RectangleShape
                    )
                    .clickable(
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                    ) { onSelect(choice) }
                    .semantics(mergeDescendants = true) {
                        contentDescription = "${choice.label()} accent"
                        this.selected = active
                    },
                contentAlignment = Alignment.Center
            ) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = active,
                    enter = fadeIn(motionSpec(Motion.Fast)) + scaleIn(
                        initialScale = 0.6f,
                        animationSpec = motionSpec(Motion.Fast),
                    ),
                    exit = fadeOut(motionSpec(Motion.Fast)) + scaleOut(
                        targetScale = 0.6f,
                        animationSpec = motionSpec(Motion.Fast),
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        tint = palette.onAccent,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun AboutAppPage() {
    SettingsCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.PhotoLibrary,
                contentDescription = null,
                tint = Violet400,
                modifier = Modifier.size(30.dp)
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "VGallery",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Version ${versionWithAbi(BuildConfig.VERSION_NAME)}",
                    fontSize = 11.sp, lineHeight = 15.sp,
                    color = TextMuted
                )
            }
        }
    }

    SettingsSectionHeader("What's inside")

    SettingsCard {
        AboutBullet(
            icon = Icons.Outlined.Folder,
            title = "Folder-wise gallery",
            body = "Every album on the device, newest folders first, with item count and folder size. " +
                "Photos and Videos tabs keep each kind one tap away, and every folder opens as a grid or a list."
        )
        HorizontalDivider(color = SurfaceElevated, thickness = 0.5.dp)
        AboutBullet(
            icon = Icons.Filled.PlayArrow,
            title = "Continuous viewer",
            body = "Scroll every photo and video in one feed, pinch to zoom 1x-10x, and tap Autoplay " +
                "to watch the whole feed: each item comes to the middle and the feed glides on to " +
                "the next, and how long a photo holds is yours to set in Settings."
        )
        HorizontalDivider(color = SurfaceElevated, thickness = 0.5.dp)
        AboutBullet(
            icon = Icons.Outlined.PhotoLibrary,
            title = "Trash and move",
            body = "Deleting goes to a Google Photos style Trash first, restorable for 30 days — " +
                "the Trash lives in Settings. Items can also be moved to another folder without " +
                "leaving the app."
        )
        HorizontalDivider(color = SurfaceElevated, thickness = 0.5.dp)
        AboutBullet(
            icon = Icons.Outlined.Update,
            title = "Updates from inside the app",
            body = "When a new release is out, VGallery says so and can download and install it " +
                "without a browser. Android asks for one confirmation before installing."
        )
    }

    SettingsSectionHeader("Privacy")

    SettingsCard {
        AboutBullet(
            icon = Icons.Outlined.WifiOff,
            title = "Online for updates only",
            body = "The only network call VGallery makes is the update check: it asks GitHub for " +
                "the newest release tag and, if you tap Update now, downloads that APK. No photo, " +
                "file name or identifier is ever sent, and there is no account, ad or analytics. " +
                "Turn off Automatic update check and the app makes no network call at all."
        )
        HorizontalDivider(color = SurfaceElevated, thickness = 0.5.dp)
        AboutBullet(
            icon = Icons.Outlined.Lock,
            title = "Your photos stay yours",
            body = "The app only reads the media on this device through Android's MediaStore. " +
                "Albums, Trash and settings are stored locally, and uninstalling removes them."
        )
    }
}

@Composable
private fun AboutDeveloperPage(onOpenLink: (String) -> Unit) {
    SettingsCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.Person,
                contentDescription = null,
                tint = Violet400,
                modifier = Modifier.size(30.dp)
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "M Junaid",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Android developer \u2022 mjunaid.me",
                    fontSize = 11.sp, lineHeight = 15.sp,
                    color = TextMuted
                )
            }
        }
    }

    SettingsSectionHeader("About the developer")

    SettingsCard {
        Text(
            text = "VGallery is made by one developer who wanted a gallery that simply shows " +
                "your photos and videos. No account, no ads, no feed, no uploads \u2014 just the " +
                "albums already on the device, opened fast.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            modifier = Modifier.padding(16.dp)
        )
        HorizontalDivider(color = SurfaceElevated, thickness = 0.5.dp)
        Text(
            text = "Ideas and bug reports from real use shape what gets built next: folder-wise " +
                "albums, the Trash, move-to-folder, the continuous viewer, pinch zoom and autoplay " +
                "all came from that feedback. If something feels wrong, tell me and it gets fixed " +
                "in the next build.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            modifier = Modifier.padding(16.dp)
        )
    }

    SettingsSectionHeader("Developer")

    SettingsCard {
        SettingsClickItem(
            icon = Icons.Outlined.Language,
            title = "mjunaid.me",
            subtitle = "Website \u2014 opens in your browser",
            onClick = { onOpenLink(DEVELOPER_WEBSITE_URL) }
        )
        HorizontalDivider(color = SurfaceElevated, thickness = 0.5.dp)
        SettingsClickItem(
            icon = Icons.Outlined.Code,
            title = "Source code",
            subtitle = "github.com/$UPDATE_REPO \u2014 opens on GitHub",
            onClick = { onOpenLink(SOURCE_REPO_URL) }
        )
        HorizontalDivider(color = SurfaceElevated, thickness = 0.5.dp)
        SettingsClickItem(
            icon = Icons.Outlined.Email,
            title = "Contact",
            subtitle = "Bug reports and ideas on the issue tracker",
            onClick = { onOpenLink("$SOURCE_REPO_URL/issues") }
        )
    }
}

@Composable
private fun AboutBullet(icon: ImageVector, title: String, body: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Violet400,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = title,
                fontSize = 14.sp, lineHeight = 18.sp,
                color = TextPrimary,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = body,
                fontSize = 11.sp, lineHeight = 15.sp,
                color = TextMuted
            )
        }
    }
}

@Composable
private fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = Violet400,
        modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp)
    )
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        shape = RectangleShape,
        colors = CardDefaults.cardColors(containerColor = SurfaceVariant)
    ) {
        Column(content = content)
    }
}

@Composable
private fun SettingsSwitchItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressedBackground by animateColorAsState(
        targetValue = if (pressed) SurfaceElevated.copy(alpha = 0.55f) else Color.Transparent,
        animationSpec = motionSpec(Motion.Fast),
        label = "rowPressedBackground",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(pressedBackground)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
            ) { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Violet400,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp, lineHeight = 18.sp,
                color = TextPrimary
            )
            Text(
                text = subtitle,
                fontSize = 11.sp, lineHeight = 15.sp,
                color = TextMuted
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun SettingsStepperItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    value: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    decreaseContentDescription: String,
    increaseContentDescription: String,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Violet400,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp, lineHeight = 18.sp,
                color = TextPrimary
            )
            Text(
                text = subtitle,
                fontSize = 11.sp, lineHeight = 15.sp,
                color = TextMuted
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        IconButton(
            onClick = onDecrease,
            enabled = canDecrease,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Remove,
                contentDescription = decreaseContentDescription,
                tint = if (canDecrease) TextPrimary else TextDisabled,
                modifier = Modifier.size(20.dp)
            )
        }
        Crossfade(targetState = value, animationSpec = motionSpec(Motion.Standard), label = "stepperValue") { text ->
            Text(
                text = text,
                fontSize = 14.sp, lineHeight = 18.sp,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(min = 34.dp)
            )
        }
        IconButton(
            onClick = onIncrease,
            enabled = canIncrease,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Add,
                contentDescription = increaseContentDescription,
                tint = if (canIncrease) TextPrimary else TextDisabled,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun SettingsClickItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressedBackground by animateColorAsState(
        targetValue = if (pressed) SurfaceElevated.copy(alpha = 0.55f) else Color.Transparent,
        animationSpec = motionSpec(Motion.Fast),
        label = "rowPressedBackground",
    )
    // The chevron leans into the tap, the way a real affordance would.
    val chevronShift by animateDpAsState(
        targetValue = if (pressed) 3.dp else 0.dp,
        animationSpec = motionSpec(Motion.Fast),
        label = "chevronShift",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RectangleShape)
            .background(pressedBackground)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Violet400,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp, lineHeight = 18.sp,
                color = TextPrimary
            )
            Text(
                text = subtitle,
                fontSize = 11.sp, lineHeight = 15.sp,
                color = TextMuted
            )
        }
        Icon(
            imageVector = Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = TextDisabled,
            modifier = Modifier
                .offset(x = chevronShift)
                .size(20.dp)
        )
    }
}

/** App-only tag folders: create / rename / delete. Never writes to device storage. */
@Composable
private fun TagFoldersSettingsSection(
    viewModel: TagFoldersViewModel = hiltViewModel(),
) {
    val tags by viewModel.tags.collectAsStateWithLifecycle()
    var showCreate by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<com.vgallery.app.data.gallery.TagFolder?>(null) }
    var deleteTarget by remember { mutableStateOf<com.vgallery.app.data.gallery.TagFolder?>(null) }
    var draftName by remember { mutableStateOf("") }

    SettingsSectionHeader("Tag folders")

    SettingsCard {
        SettingsClickItem(
            icon = Icons.Outlined.Add,
            title = "Create tag folder",
            subtitle = "App-only label — does not create a folder on storage",
            onClick = {
                draftName = ""
                showCreate = true
            },
        )
        AnimatedVisibility(
            visible = tags.isNotEmpty(),
            enter = motionEnter(expandVertically = true),
            exit = motionExit(shrinkVertically = true),
        ) {
            Column {
                HorizontalDivider(color = SurfaceElevated, thickness = 0.5.dp)
                tags.forEachIndexed { index, tag ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Label,
                            contentDescription = null,
                            tint = Violet400,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tag.name,
                                fontSize = 14.sp, lineHeight = 18.sp,
                                color = TextPrimary,
                            )
                            Text(
                                text = when {
                                    tag.isEmpty -> "Empty — add media from Gallery"
                                    else -> {
                                        val parts = buildList {
                                            if (tag.folderNames.isNotEmpty()) {
                                                add("${tag.folderNames.size} folder${if (tag.folderNames.size == 1) "" else "s"}")
                                            }
                                            if (tag.mediaUris.isNotEmpty()) {
                                                add("${tag.mediaUris.size} item${if (tag.mediaUris.size == 1) "" else "s"}")
                                            }
                                        }
                                        parts.joinToString(" · ")
                                    }
                                },
                                fontSize = 11.sp, lineHeight = 15.sp,
                                color = TextMuted,
                            )
                        }
                        IconButton(onClick = {
                            draftName = tag.name
                            renameTarget = tag
                        }) {
                            Icon(Icons.Outlined.Edit, contentDescription = "Rename", tint = TextSecondary)
                        }
                        IconButton(onClick = { deleteTarget = tag }) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete", tint = TextSecondary)
                        }
                    }
                    if (index < tags.lastIndex) {
                        HorizontalDivider(color = SurfaceElevated, thickness = 0.5.dp)
                    }
                }
            }
        }
    }

    if (showCreate) {
        TagNameDialog(
            title = "New tag folder",
            initial = draftName,
            confirmLabel = "Create",
            onDismiss = { showCreate = false },
            onConfirm = { name ->
                viewModel.createTag(name)
                showCreate = false
            },
        )
    }
    renameTarget?.let { tag ->
        TagNameDialog(
            title = "Rename tag",
            initial = draftName,
            confirmLabel = "Save",
            onDismiss = { renameTarget = null },
            onConfirm = { name ->
                viewModel.renameTag(tag.id, name)
                renameTarget = null
            },
        )
    }
    deleteTarget?.let { tag ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = SurfaceVariant,
            title = { Text("Delete \"${tag.name}\"?", color = TextPrimary) },
            text = {
                Text(
                    "Removes the tag only. Photos and folders on your device stay where they are.",
                    color = TextSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteTag(tag.id)
                    deleteTarget = null
                }) {
                    Text("Delete", color = Color(0xFFE57373))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("Cancel", color = TextSecondary)
                }
            },
        )
    }
}

@Composable
private fun TagNameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceVariant,
        title = { Text(title, color = TextPrimary) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
                placeholder = { Text("Name", color = TextMuted) },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(value) },
                enabled = value.trim().isNotEmpty(),
            ) {
                Text(confirmLabel, color = Violet400)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        },
    )
}

/**
 * Telegram / TeleDrive: the api credentials, the phone → code → password login, the account
 * status and sign-out. api_hash is encrypted by the Keystore-backed cipher before it is stored.
 */
@Composable
private fun TelegramSettingsSection(
    onOpenTeleDrive: () -> Unit,
    viewModel: TelegramSettingsViewModel = hiltViewModel(),
) {
    val apiId by viewModel.apiId.collectAsStateWithLifecycle()
    val hasApiHash by viewModel.hasApiHash.collectAsStateWithLifecycle()
    val auth by viewModel.authState.collectAsStateWithLifecycle()
    val account by viewModel.accountName.collectAsStateWithLifecycle()
    val channel by viewModel.channelTitle.collectAsStateWithLifecycle()
    val cacheSize by viewModel.cacheSize.collectAsStateWithLifecycle()
    val actionError by viewModel.actionError.collectAsStateWithLifecycle()
    val indexWarning by viewModel.indexWarning.collectAsStateWithLifecycle()

    var apiIdDraft by remember(apiId) { mutableStateOf(apiId) }
    var apiHashDraft by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmClearCache by remember { mutableStateOf(false) }
    // Phone stays the default; QR is opt-in and only shown while signing in.
    var mode by rememberSaveable { mutableStateOf(TelegramLoginMode.PHONE) }
    var qrRequested by rememberSaveable { mutableStateOf(false) }

    SettingsCard {
        Column(modifier = Modifier.padding(16.dp)) {
            SettingsRowTitle(
                icon = Icons.Outlined.Cloud,
                title = "TeleDrive account",
                subtitle = when (val state = auth) {
                    is TelegramClient.AuthState.Ready -> account ?: "Signed in"
                    is TelegramClient.AuthState.WaitCode -> "Enter the login code Telegram sent you"
                    is TelegramClient.AuthState.WaitPassword -> "Two-step verification password"
                    is TelegramClient.AuthState.WaitPhoneNumber -> "Signed out — sign in with your phone number"
                    is TelegramClient.AuthState.Failed -> state.message
                    is TelegramClient.AuthState.LoggingOut -> "Signing out…"
                    is TelegramClient.AuthState.Closed -> "Signed out"
                    is TelegramClient.AuthState.Starting,
                    is TelegramClient.AuthState.WaitTdlibParameters -> "Connecting…"
                    else -> "Not connected"
                },
            )
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = apiIdDraft,
                onValueChange = { apiIdDraft = it.filter { c -> c.isDigit() } },
                label = { Text("api_id") },
                placeholder = { Text("1234567", color = TextMuted) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = apiHashDraft,
                onValueChange = { apiHashDraft = it.trim() },
                label = { Text("api_hash") },
                placeholder = {
                    Text(
                        text = if (hasApiHash) "Saved — enter a new one to replace it" else "32-character hex code",
                        color = TextMuted,
                    )
                },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = {
                    viewModel.saveCredentials(apiIdDraft, apiHashDraft)
                    apiHashDraft = ""
                }
            ) {
                Text("Save")
            }
            Text(
                text = "Create an app at my.telegram.org to get these. api_hash is stored " +
                    "encrypted by this device's Keystore.",
                color = TextMuted,
                fontSize = 10.sp,
                lineHeight = 14.sp,
                modifier = Modifier.padding(top = 6.dp),
            )
        }

        HorizontalDivider(color = SurfaceElevated, thickness = 0.5.dp)

        when (val state = auth) {
            is TelegramClient.AuthState.WaitPhoneNumber -> Column(Modifier.padding(16.dp)) {
                TelegramLoginModeToggle(mode = mode, onSelect = { mode = it })
                Spacer(Modifier.height(12.dp))
                if (mode == TelegramLoginMode.QR) {
                    Text(
                        text = "Scan this code with Telegram on a phone that is already signed in " +
                            "(Settings › Devices › Link Desktop Device).",
                        color = TextMuted,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            qrRequested = true
                            viewModel.requestQrLogin()
                        },
                        enabled = qrRequested.not(),
                    ) {
                        Text(if (qrRequested) "Waiting for Telegram…" else "Show QR code")
                    }
                } else {
                    TelegramField(
                        value = phone,
                        onValueChange = { phone = it },
                        label = "Phone number",
                        placeholder = "+1234567890",
                        keyboardType = KeyboardType.Phone,
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { viewModel.sendPhone(phone) }, enabled = phone.isNotBlank()) {
                        Text("Send code")
                    }
                }
            }

            is TelegramClient.AuthState.WaitOtherDevice -> Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                TelegramLoginModeToggle(mode = mode, onSelect = { mode = it })
                Spacer(Modifier.height(12.dp))
                if (mode == TelegramLoginMode.QR) {
                    Text(
                        text = "Scan with Telegram to sign in",
                        color = TextPrimary,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    // TDLib pushes a fresh link whenever the token expires: the bitmap is
                    // keyed on the link, so it simply re-renders. Encoding runs off the main
                    // thread: zxing allocates a full matrix and bitmap per link.
                    val qr by produceState<Bitmap?>(initialValue = null, state.link) {
                        value = withContext(Dispatchers.Default) {
                            runCatching { telegramQrBitmap(state.link) }.getOrNull()
                        }
                    }
                    val bitmap = qr
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "Telegram login QR code",
                            modifier = Modifier.size(220.dp),
                        )
                    } else {
                        Text("Could not draw the QR code.", color = ErrorRed, fontSize = 11.sp)
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "This code refreshes by itself.",
                        color = TextMuted,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                    )
                } else {
                    // Switching back from QR: sending a phone number moves TDLib on to the
                    // code step.
                    TelegramField(
                        value = phone,
                        onValueChange = { phone = it },
                        label = "Phone number",
                        placeholder = "+1234567890",
                        keyboardType = KeyboardType.Phone,
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { viewModel.sendPhone(phone) }, enabled = phone.isNotBlank()) {
                        Text("Send code")
                    }
                }
            }

            is TelegramClient.AuthState.WaitCode -> Column(Modifier.padding(16.dp)) {
                Text(
                    text = listOfNotNull(
                        state.phoneNumber?.let { "Code sent to $it" },
                        state.hint,
                    ).joinToString(" · "),
                    color = TextMuted,
                    fontSize = 11.sp,
                )
                Spacer(Modifier.height(8.dp))
                TelegramField(
                    value = code,
                    onValueChange = { code = it },
                    label = "Login code",
                    keyboardType = KeyboardType.Number,
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        viewModel.submitCode(code)
                        code = ""
                    },
                    enabled = code.isNotBlank(),
                ) {
                    Text("Sign in")
                }
            }

            is TelegramClient.AuthState.WaitPassword -> Column(Modifier.padding(16.dp)) {
                state.hint?.let {
                    Text("Hint: $it", color = TextMuted, fontSize = 11.sp)
                    Spacer(Modifier.height(8.dp))
                }
                TelegramField(
                    value = password,
                    onValueChange = { password = it },
                    label = "Two-step password",
                    password = true,
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        viewModel.submitPassword(password)
                        password = ""
                    },
                    enabled = password.isNotEmpty(),
                ) {
                    Text("Confirm")
                }
            }

            is TelegramClient.AuthState.Ready -> Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(account ?: "Telegram", color = TextPrimary, fontSize = 14.sp)
                    Text(channel ?: "VGallery Drive", color = TextMuted, fontSize = 11.sp)
                }
                TextButton(onClick = viewModel::signOut) {
                    Text("Sign out", color = TextSecondary)
                }
            }

            is TelegramClient.AuthState.Failed -> Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = state.message,
                    color = ErrorRed,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = viewModel::retry) {
                    Text("Retry", color = Violet400)
                }
            }

            else -> Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = when (state) {
                        is TelegramClient.AuthState.Idle -> "Add api_id and api_hash to connect."
                        is TelegramClient.AuthState.Starting,
                        is TelegramClient.AuthState.WaitTdlibParameters -> "Connecting to Telegram…"
                        is TelegramClient.AuthState.LoggingOut -> "Signing out…"
                        is TelegramClient.AuthState.Closed -> "Signed out."
                        else -> ""
                    },
                    color = TextMuted,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f),
                )
                if (state is TelegramClient.AuthState.Closed) {
                    TextButton(onClick = viewModel::retry) {
                        Text("Connect", color = Violet400)
                    }
                }
            }
        }

        actionError?.let { message ->
            Text(
                text = message,
                color = ErrorRed,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }

        indexWarning?.let { message ->
            Text(
                text = message,
                color = ErrorRed,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }

        HorizontalDivider(color = SurfaceElevated, thickness = 0.5.dp)

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("TeleDrive cache", color = TextPrimary, fontSize = 14.sp)
                Text(
                    text = "${formatDriveSize(cacheSize)} of downloaded media and thumbnails",
                    color = TextMuted,
                    fontSize = 11.sp,
                )
            }
            TextButton(onClick = { confirmClearCache = true }, enabled = cacheSize > 0) {
                Text(
                    text = "Clear",
                    color = if (cacheSize > 0) Violet400 else TextDisabled,
                )
            }
        }

        HorizontalDivider(color = SurfaceElevated, thickness = 0.5.dp)

        SettingsClickItem(
            icon = Icons.Outlined.Cloud,
            title = "Open TeleDrive",
            subtitle = "Browse the library stored in your Telegram channel",
            onClick = onOpenTeleDrive,
        )
    }

    if (confirmClearCache) {
        AlertDialog(
            onDismissRequest = { confirmClearCache = false },
            containerColor = SurfaceVariant,
            title = { Text("Clear TeleDrive cache?", color = TextPrimary) },
            text = {
                Text(
                    "Downloaded photos, videos and thumbnails are removed from this device. " +
                        "The TeleDrive index and the files in Telegram are not touched.",
                    color = TextSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clearCache()
                    confirmClearCache = false
                }) {
                    Text("Clear", color = ErrorRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearCache = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            },
        )
    }
}

/** How to sign in to Telegram: the phone → code flow (default) or a QR scanned by another device. */
private enum class TelegramLoginMode { PHONE, QR }

/** Two square-corner segments; the active one is the accent, like the TeleDrive tabs. */
@Composable
private fun TelegramLoginModeToggle(mode: TelegramLoginMode, onSelect: (TelegramLoginMode) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TelegramLoginMode.entries.forEach { option ->
            val active = option == mode
            Box(
                modifier = Modifier
                    .weight(1f)
                    .background(if (active) Violet500 else SurfaceElevated)
                    .clickable { onSelect(option) }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (option == TelegramLoginMode.PHONE) "Phone" else "QR code",
                    color = if (active) OnAccent else TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun TelegramField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String? = null,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = if (placeholder != null) {
            { Text(placeholder, color = TextMuted) }
        } else {
            null
        },
        singleLine = true,
        visualTransformation = if (password) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = Modifier.fillMaxWidth(),
    )
}
