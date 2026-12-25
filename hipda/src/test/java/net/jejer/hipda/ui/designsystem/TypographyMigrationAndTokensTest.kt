package net.jejer.hipda.ui.designsystem

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import net.jejer.hipda.data.settings.AppSettings
import net.jejer.hipda.data.settings.FakeSettingsRepository
import net.jejer.hipda.data.settings.LineSpacing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TypographyMigrationAndTokensTest {

    @Test
    fun legacyFontStepMigration_clampsToNewTitleBodyRange() {
        assertEquals(14, AppSettings.migrateLegacyFontStepToSp(0))
        assertEquals(16, AppSettings.migrateLegacyFontStepToSp(2))
        assertEquals(20, AppSettings.migrateLegacyFontStepToSp(5))
        assertEquals(28, AppSettings.migrateLegacyFontStepToSp(9)) // clamped from legacy 30sp
        assertEquals(14, AppSettings.migrateLegacyFontStepToSp(-5))
        assertEquals(28, AppSettings.migrateLegacyFontStepToSp(99))
    }

    @Test
    fun legacyLineSpacingMigration_andSnapStep005() {
        assertEquals(1.45f, AppSettings.migrateLegacyLineSpacing(LineSpacing.COMPACT), 0.001f)
        assertEquals(1.60f, AppSettings.migrateLegacyLineSpacing(LineSpacing.STANDARD), 0.001f)
        assertEquals(1.85f, AppSettings.migrateLegacyLineSpacing(LineSpacing.LOOSE), 0.001f)

        assertEquals(1.10f, AppSettings.snapLineHeightMultiplier(0.5f), 0.001f)
        assertEquals(2.20f, AppSettings.snapLineHeightMultiplier(4.0f), 0.001f)
        assertEquals(1.60f, AppSettings.snapLineHeightMultiplier(Float.NaN), 0.001f)
        assertEquals(1.65f, AppSettings.snapLineHeightMultiplier(1.63f), 0.001f)
        assertEquals(1.85f, AppSettings.snapLineHeightMultiplier(1.86f), 0.001f)
    }

    @Test
    fun hiTypographyTokens_independentTitleBodyAndChromeClamp() {
        val tokens = hiTypographyTokens(
            titleFontSizeSp = 22,
            bodyFontSizeSp = 13,
            lineHeightMultiplier = 1.95f,
        )
        assertEquals(22f, tokens.threadTitle.fontSize.value, 0.001f)
        assertEquals(22f * HI_LIST_TITLE_LINE_HEIGHT_MULTIPLIER, tokens.threadTitle.lineHeight.value, 0.01f)
        assertEquals(13f, tokens.postBody.fontSize.value, 0.001f)
        assertEquals(13f * 1.95f, tokens.postBody.lineHeight.value, 0.01f)
        // Chrome delta clamped to [-2, +2]: 13 - 16 = -3 -> -2 -> titleMedium stays 14sp
        assertEquals(14f, tokens.materialTypography.titleMedium.fontSize.value, 0.001f)

        val largeTokens = hiTypographyTokens(titleFontSizeSp = 40, bodyFontSizeSp = 40, lineHeightMultiplier = 3.0f)
        assertEquals(28f, largeTokens.threadTitle.fontSize.value, 0.001f)
        assertEquals(28f, largeTokens.postBody.fontSize.value, 0.001f)
        assertEquals(2.20f, largeTokens.lineHeightMultiplier, 0.001f)
        assertEquals(18f, largeTokens.materialTypography.titleMedium.fontSize.value, 0.001f)

        val tightTokens = hiTypographyTokens(titleFontSizeSp = 16, bodyFontSizeSp = 16, lineHeightMultiplier = 1.10f)
        assertEquals(1.10f, tightTokens.lineHeightMultiplier, 0.001f)
        assertEquals(16f * 1.10f, tightTokens.postBody.lineHeight.value, 0.01f)
        assertEquals(false, tightTokens.postBody.platformStyle?.paragraphStyle?.includeFontPadding)
    }

    @Test
    fun fakeSettingsRepository_resetTypographyDefaultsRestoresAllFields() = runTest {
        val repo = FakeSettingsRepository()
        repo.setLinkTitleBodyFontSize(false)
        repo.setTitleFontSizeSp(24)
        repo.setBodyFontSizeSp(13)
        repo.setLineHeightMultiplier(2.05f)
        repo.setReadingFontId("online_zqfs.ttf")

        val changed = repo.settings.first()
        assertFalse(changed.linkTitleBodyFontSize)
        assertEquals(24, changed.titleFontSizeSp)
        assertEquals(13, changed.bodyFontSizeSp)
        assertEquals(2.05f, changed.lineHeightMultiplier, 0.001f)
        assertEquals("online_zqfs.ttf", changed.readingFontId)

        repo.resetTypographyDefaults()
        val reset = repo.settings.first()
        assertTrue(reset.linkTitleBodyFontSize)
        assertEquals(AppSettings.DEFAULT_TITLE_FONT_SIZE_SP, reset.titleFontSizeSp)
        assertEquals(AppSettings.DEFAULT_BODY_FONT_SIZE_SP, reset.bodyFontSizeSp)
        assertEquals(AppSettings.DEFAULT_LINE_HEIGHT_MULTIPLIER, reset.lineHeightMultiplier, 0.001f)
        assertEquals(AppSettings.READING_FONT_SYSTEM_DEFAULT, reset.readingFontId)
        assertEquals(AppSettings.DEFAULT_FONT_STEP, reset.fontStep)
        assertEquals(LineSpacing.STANDARD, reset.lineSpacing)
    }

    @Test
    fun forumListPreviewExpanded_defaultsFalse_andAutoHideTopBarDefaultsTrue() {
        val defaults = AppSettings()
        assertFalse(defaults.forumListPreviewExpanded)
        assertTrue(defaults.autoHideTopBarOnScroll)
    }

    @Test
    fun sortSpecimenFontIds_prioritizesActiveAndDownloadedFontsAfterSystemDefault() {
        val curated = listOf("c1", "c2", "c3")
        val installed = mapOf(
            "local_old.ttf" to 100L,
            "c3" to 300L,
            "local_new.ttf" to 200L,
        )
        val names = mapOf(
            "local_old.ttf" to "旧本地字体",
            "c3" to "朱雀仿宋",
            "local_new.ttf" to "新本地字体",
        )
        val ordered = net.jejer.hipda.feature.common.sortSpecimenFontIds(
            activeFontId = "local_old.ttf",
            installedFontLastModified = installed,
            displayNamesById = names,
            curatedFontIds = curated,
        )
        // 系统默认首位 -> 当前选中的已下载字体 -> 其余已下载字体按时间倒序 -> 系统衬线 -> 未下载精选
        assertEquals(
            listOf(
                AppSettings.READING_FONT_SYSTEM_DEFAULT,
                "local_old.ttf",
                "c3",
                "local_new.ttf",
                AppSettings.READING_FONT_SYSTEM_SERIF,
                "c1",
                "c2",
            ),
            ordered,
        )

        // 当系统衬线处于选中态时，紧跟系统默认排第 2 位
        val orderedWithSerif = net.jejer.hipda.feature.common.sortSpecimenFontIds(
            activeFontId = AppSettings.READING_FONT_SYSTEM_SERIF,
            installedFontLastModified = installed,
            displayNamesById = names,
            curatedFontIds = curated,
        )
        assertEquals(AppSettings.READING_FONT_SYSTEM_DEFAULT, orderedWithSerif[0])
        assertEquals(AppSettings.READING_FONT_SYSTEM_SERIF, orderedWithSerif[1])
        assertEquals("c3", orderedWithSerif[2])
    }
}
