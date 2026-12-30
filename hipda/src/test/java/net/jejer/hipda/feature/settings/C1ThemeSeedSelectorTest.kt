package net.jejer.hipda.feature.settings

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import android.Manifest
import android.app.Application
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import kotlin.math.abs
import kotlin.math.roundToInt
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.FakeSettingsRepository
import net.jejer.hipda.data.settings.LightBackground
import net.jejer.hipda.data.settings.ThemeMode
import net.jejer.hipda.feature.app.SidebarThemePaletteDialog
import net.jejer.hipda.feature.common.FeatureScreenshotQualifiers
import net.jejer.hipda.feature.common.HiThemeSettingsAdapter
import net.jejer.hipda.feature.common.SettingsGroup
import net.jejer.hipda.service.NotificationScheduler
import net.jejer.hipda.testing.withAnimatorDurationScale
import net.jejer.hipda.ui.designsystem.HiColorPresets
import net.jejer.hipda.ui.designsystem.HiLightBackground
import net.jejer.hipda.ui.designsystem.HiTheme
import net.jejer.hipda.ui.designsystem.HiThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 两个入口的色板原色、互斥选择、Android 11 回退与全部 20 预设可点击语义测试。
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = FeatureScreenshotQualifiers.PHONE_411_891)
class C1ThemeSeedSelectorTest {

    @Before
    fun grantNotificationPermission() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test
    fun ngClassic_dialogOnlyHighlightsCurrentModeAndPreservesTheBrandBlue() = withAnimatorDurationScale(0f) {
        setContent {
            HiTheme(themeMode = HiThemeMode.LIGHT) {
                SidebarThemePaletteDialog(
                    settings = AppSettings(themeMode = ThemeMode.LIGHT),
                    onSelectThemeMode = {},
                    onSelectDarkBackground = {},
                    onSelectLightBackground = {},
                    onSelectThemeSeed = {},
                    onToggleNavBarTinted = {},
                    onDismiss = {},
                )
            }
        }
        onNodeWithText("浅色").assertIsSelected()
        onNodeWithText("跟随系统").assertIsNotSelected()
        onNodeWithText("深色").assertIsNotSelected()
        val swatch = onNodeWithContentDescription(HiColorPresets.Brand.label).performScrollTo()
            .assertIsSelected().captureToImage().asAndroidBitmap()
        assertColorClose("经典蓝色板", HiColorPresets.Brand.color, swatch.getPixel(swatch.width / 2, swatch.height / 2))
        val done = onNodeWithText("完成").captureToImage().asAndroidBitmap()
        assertColorClose("经典蓝按钮", HiColorPresets.Brand.color, done.getPixel(done.width / 8, done.height / 2))
    }

    @Test
    fun darkPalette_keepsAllColorCentersAndWritesEachSwitchOnce() = withAnimatorDurationScale(0f) {
        var settings by mutableStateOf(AppSettings(themeMode = ThemeMode.DARK, navBarTinted = false))
        val changes = mutableListOf<String>()
        setContent {
            HiTheme(themeMode = HiThemeMode.DARK, eInkMode = settings.eInkModeEnabled) {
                SidebarThemePaletteDialog(
                    settings = settings,
                    onSelectThemeMode = {},
                    onSelectDarkBackground = {},
                    onSelectLightBackground = {},
                    onSelectThemeSeed = {},
                    onToggleNavBarTinted = {
                        changes += "tint:$it"
                        settings = settings.copy(navBarTinted = it)
                    },
                    onToggleEInkMode = {
                        changes += "ink:$it"
                        settings = settings.copy(eInkModeEnabled = it)
                    },
                    onDismiss = {},
                )
            }
        }
        HiColorPresets.ALL.forEach { preset ->
            val swatch = onNodeWithContentDescription(preset.label).performScrollTo().captureToImage().asAndroidBitmap()
            assertColorClose(preset.label, preset.color, swatch.getPixel(swatch.width / 2, swatch.height / 2))
        }
        onNodeWithText("系统栏着色").performScrollTo().assertIsOff().performClick().assertIsOn()
        onNodeWithText("墨水屏模式").assertIsOff().performClick().assertIsOn()
        onNodeWithContentDescription(HiColorPresets.Brand.label).assertDoesNotExist()
        onNodeWithText("墨水屏模式").performClick().assertIsOff()
        onNodeWithText("系统栏着色").performScrollTo().assertIsOn()
        assertEquals(listOf("tint:true", "ink:true", "ink:false"), changes)
    }

    @Test
    fun selectedDot_keepsPresetColorOnWarmPaperWithConcentricRingAndNoWhiteCheckmark() = withAnimatorDurationScale(0f) {
        val repo = FakeSettingsRepository(
            AppSettings(
                themeMode = ThemeMode.LIGHT,
                lightBackground = LightBackground.WARM_PAPER,
                themeSeed = HiColorPresets.Brand.id,
            ),
        )
        val vm = buildVm(repo)
        var screenBg = Color.Unspecified

        setContent {
            val uiState by vm.uiState.collectAsStateWithLifecycle()
            val cfg = HiThemeSettingsAdapter.toThemeConfig(uiState.settings)
            HiTheme(
                themeMode = cfg.themeMode,
                pureBlack = cfg.pureBlack,
                seed = cfg.seed,
                fontSizeStep = cfg.fontSizeStep,
                lineHeightPreset = cfg.lineHeightPreset,
                lightBackground = cfg.lightBackground,
            ) {
                val bg = MaterialTheme.colorScheme.surfaceContainerLow
                SideEffect { screenBg = bg }
                SettingsDetailPane(
                    group = SettingsGroup.Appearance,
                    viewModel = vm,
                    onOpenSystemNotificationSettings = { true },
                    showBack = true,
                    onBack = {},
                    blacklistContent = { _, _ -> },
                    contentPadding = PaddingValues(0.dp),
                    externalLinkOpener = { false },
                )
            }
        }
        waitForIdle()

        val brandNode = onNodeWithContentDescription(HiColorPresets.Brand.label).performScrollTo()
        brandNode.assertIsSelected()
        val brandBmp = brandNode.captureToImage().asAndroidBitmap()
        val cx = brandBmp.width / 2
        val cy = brandBmp.height / 2
        val pxPerDp = brandBmp.width / 48f

        val centerPixel = brandBmp.getPixel(cx, cy)
        assertColorClose("选中圆点中心应保留品牌蓝", Color(0xFF33B6EA), centerPixel)
        assertNotEquals("选中圆点中心不得显示白勾", Color.White.toArgb(), centerPixel)

        // 2dp 留白间隙（半径 ~15dp 处）应透出背景色
        val gapPixel = brandBmp.getPixel(cx + (15f * pxPerDp).roundToInt(), cy)
        assertColorClose("选中圆点 2dp 留白间隙应为背景色", screenBg, gapPixel)

        // 同心外环（半径 ~17dp 处）应与内芯同色
        val ringPixel = brandBmp.getPixel(cx + (17f * pxPerDp).roundToInt(), cy)
        assertColorClose("选中圆点同心外环应与内芯同色", HiColorPresets.Brand.color, ringPixel)

        val redNode = onNodeWithContentDescription(HiColorPresets.Red.label).performScrollTo()
        redNode.assertIsNotSelected()
        val redBmp = redNode.captureToImage().asAndroidBitmap()
        assertColorClose("未选圆点中心应保留预设原色", HiColorPresets.Red.color, redBmp.getPixel(cx, cy))
        assertColorClose("未选圆点外圈处应为背景色（无选中外环）", screenBg, redBmp.getPixel(cx + (15f * pxPerDp).roundToInt(), cy))
    }

    @Test
    fun wallpaperActiveOnApi34_keepsAll20PresetsAtFullColorAndMutuallyExclusive() = withAnimatorDurationScale(0f) {
        val repo = FakeSettingsRepository(
            AppSettings(
                themeMode = ThemeMode.LIGHT,
                lightBackground = LightBackground.STANDARD,
                themeSeed = AppSettings.THEME_SEED_WALLPAPER,
            ),
        )
        val vm = buildVm(repo)
        var screenBg = Color.Unspecified

        setContent {
            val uiState by vm.uiState.collectAsStateWithLifecycle()
            val cfg = HiThemeSettingsAdapter.toThemeConfig(uiState.settings)
            HiTheme(
                themeMode = cfg.themeMode,
                pureBlack = cfg.pureBlack,
                seed = cfg.seed,
                fontSizeStep = cfg.fontSizeStep,
                lineHeightPreset = cfg.lineHeightPreset,
                lightBackground = cfg.lightBackground,
            ) {
                val bg = MaterialTheme.colorScheme.surfaceContainerLow
                SideEffect { screenBg = bg }
                SettingsDetailPane(
                    group = SettingsGroup.Appearance,
                    viewModel = vm,
                    onOpenSystemNotificationSettings = { true },
                    showBack = true,
                    onBack = {},
                    blacklistContent = { _, _ -> },
                    contentPadding = PaddingValues(0.dp),
                    externalLinkOpener = { false },
                )
            }
        }
        waitForIdle()

        // 跟随壁纸生效时，20 个圆点均未选中且语义与触控区正确
        onNodeWithText("跟随壁纸").performScrollTo().assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        HiColorPresets.ALL.forEach { preset ->
            onNodeWithContentDescription(preset.label)
                .performScrollTo()
                .assertIsNotSelected()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assertWidthIsAtLeast(44.dp)
                .assertHeightIsAtLeast(48.dp)
        }

        // 壁纸与色板同为可选项，未选中的圆点仍显示原色。
        val brandBmp = onNodeWithContentDescription(HiColorPresets.Brand.label)
            .performScrollTo()
            .captureToImage()
            .asAndroidBitmap()
        val cx = brandBmp.width / 2
        val cy = brandBmp.height / 2
        val pxPerDp = brandBmp.width / 48f
        assertColorClose("跟随壁纸生效时圆点仍应为品牌蓝", HiColorPresets.Brand.color, brandBmp.getPixel(cx, cy))
        assertColorClose("跟随壁纸生效时圆点外圈无选中环", screenBg, brandBmp.getPixel(cx + (15f * pxPerDp).roundToInt(), cy), tolerance = 6)

        // 20 个圆点均可点击切换并关闭跟随壁纸
        HiColorPresets.ALL.forEach { preset ->
            onNodeWithContentDescription(preset.label).performScrollTo().performClick()
            waitForIdle()
            assertEquals("点击 ${preset.id} 应持久化该预设", preset.id, repo.state.value.themeSeed)
            onNodeWithContentDescription(preset.label).assertIsSelected()
        }
        onNodeWithText("跟随壁纸").performScrollTo().assertIsNotSelected()
    }

    @Test
    @Config(sdk = [30])
    fun android11WithSavedWallpaper_selectsBrandAtFullOpacityWithRing() = withAnimatorDurationScale(0f) {
        val repo = FakeSettingsRepository(
            AppSettings(
                themeMode = ThemeMode.LIGHT,
                lightBackground = LightBackground.STANDARD,
                themeSeed = AppSettings.THEME_SEED_WALLPAPER,
            ),
        )
        val vm = buildVm(repo)
        var screenBg = Color.Unspecified

        setContent {
            val uiState by vm.uiState.collectAsStateWithLifecycle()
            val cfg = HiThemeSettingsAdapter.toThemeConfig(uiState.settings)
            HiTheme(
                themeMode = cfg.themeMode,
                pureBlack = cfg.pureBlack,
                seed = cfg.seed,
                fontSizeStep = cfg.fontSizeStep,
                lineHeightPreset = cfg.lineHeightPreset,
                lightBackground = cfg.lightBackground,
            ) {
                val bg = MaterialTheme.colorScheme.surfaceContainerLow
                SideEffect { screenBg = bg }
                SettingsDetailPane(
                    group = SettingsGroup.Appearance,
                    viewModel = vm,
                    onOpenSystemNotificationSettings = { true },
                    showBack = true,
                    onBack = {},
                    blacklistContent = { _, _ -> },
                    contentPadding = PaddingValues(0.dp),
                    externalLinkOpener = { false },
                )
            }
        }
        waitForIdle()

        onNodeWithText("跟随壁纸").assertDoesNotExist()
        val brandNode = onNodeWithContentDescription(HiColorPresets.Brand.label).performScrollTo()
        brandNode.assertIsSelected()
        onNodeWithContentDescription(HiColorPresets.Red.label).performScrollTo().assertIsNotSelected()

        val brandBmp = brandNode.captureToImage().asAndroidBitmap()
        val cx = brandBmp.width / 2
        val cy = brandBmp.height / 2
        val pxPerDp = brandBmp.width / 48f
        val expectedBrandPrimary = HiColorPresets.Brand.color

        // Android 11 不降透明度，且 Brand 显示同心选中环
        assertColorClose("Android 11 下 Brand 圆点应全不透明", expectedBrandPrimary, brandBmp.getPixel(cx, cy))
        assertColorClose("Android 11 下 Brand 2dp 留白间隙应为背景色", screenBg, brandBmp.getPixel(cx + (15f * pxPerDp).roundToInt(), cy))
        assertColorClose("Android 11 下 Brand 应显示同心选中外环", expectedBrandPrimary, brandBmp.getPixel(cx + (17f * pxPerDp).roundToInt(), cy))
    }

    @Test
    fun hiThemeState_exposesLightBackgroundInLightModeAndStandardInDarkMode() = withAnimatorDurationScale(0f) {
        val observed = mutableMapOf<String, HiLightBackground>()
        setContent {
            HiLightBackground.entries.forEach { bg ->
                HiTheme(themeMode = HiThemeMode.LIGHT, lightBackground = bg) {
                    observed["light/${bg.name}"] = HiTheme.state.lightBackground
                }
                HiTheme(themeMode = HiThemeMode.DARK, lightBackground = bg) {
                    observed["dark/${bg.name}"] = HiTheme.state.lightBackground
                }
            }
        }
        waitForIdle()
        HiLightBackground.entries.forEach { bg ->
            assertEquals("light/${bg.name}", bg, observed["light/${bg.name}"])
            assertEquals("dark/${bg.name} must resolve to STANDARD", HiLightBackground.STANDARD, observed["dark/${bg.name}"])
        }
    }

    private fun buildVm(repo: FakeSettingsRepository): SettingsViewModel = SettingsViewModel(
        settingsRepository = repo,
        notificationScheduler = object : NotificationScheduler {
            override fun syncSchedule(notificationsEnabled: Boolean) = Unit
            override suspend fun syncFromSettings() = Unit
            override fun schedule() = Unit
            override fun cancel() = Unit
        },
        cacheManager = object : SettingsCacheManager {
            override suspend fun getImageCacheSizeBytes(): Long = 0L
            override suspend fun clearImageCache(): Long = 0L
            override suspend fun clearWebCache(): Long = 0L
        },
        errorLogStore = SettingsErrorLogStore { "" },
    )

    private fun assertColorClose(label: String, expected: Color, actualArgb: Int, tolerance: Int = 4) {
        val expArgb = expected.toArgb()
        val dr = abs(AndroidColor.red(actualArgb) - AndroidColor.red(expArgb))
        val dg = abs(AndroidColor.green(actualArgb) - AndroidColor.green(expArgb))
        val db = abs(AndroidColor.blue(actualArgb) - AndroidColor.blue(expArgb))
        assertTrue(
            "$label expected=#${Integer.toHexString(expArgb)} actual=#${Integer.toHexString(actualArgb)} (dr=$dr dg=$dg db=$db)",
            dr <= tolerance && dg <= tolerance && db <= tolerance,
        )
    }
}
