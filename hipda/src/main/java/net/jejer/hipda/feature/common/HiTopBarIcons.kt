package net.jejer.hipda.feature.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 轻量 24dp 自定义矢量图标集合（模块仅依赖 `material-icons-core`）。
 */
object HiTopBarIcons {

    /** `Aa` 字号与排版图标。 */
    val TypographyAa: ImageVector by lazy {
        ImageVector.Builder("HiTopBar.TypographyAa", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // Capital A
                moveTo(3.2f, 18f)
                lineTo(7.4f, 6.2f)
                lineTo(11.6f, 18f)
                moveTo(4.7f, 14f)
                horizontalLineTo(10.1f)
                // Lowercase a
                moveTo(15.2f, 11.1f)
                curveTo(15.8f, 10.2f, 17f, 9.8f, 18.2f, 10f)
                curveTo(19.6f, 10.2f, 20.4f, 11.2f, 20.4f, 12.6f)
                verticalLineTo(18f)
                moveTo(20.4f, 14.3f)
                curveTo(19.2f, 13.7f, 16.5f, 13.5f, 15.3f, 14.6f)
                curveTo(14.3f, 15.5f, 14.5f, 17.2f, 15.7f, 17.8f)
                curveTo(17.1f, 18.4f, 19.3f, 17.7f, 20.4f, 16.6f)
            }
        }.build()
    }

    /** 帖子列表摘要展开图标（标题行 + 缩进摘要线）。 */
    val DigestExpand: ImageVector by lazy {
        ImageVector.Builder("HiTopBar.DigestExpand", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(4f, 6f); horizontalLineTo(20f)
                moveTo(4f, 10.5f); horizontalLineTo(14.5f)
                moveTo(4f, 14.5f); horizontalLineTo(12.5f)
                moveTo(4f, 18.5f); horizontalLineTo(20f)
                moveTo(17f, 10.5f); lineTo(19f, 12.5f); lineTo(21f, 10.5f)
            }
        }.build()
    }

    /** 帖子列表摘要收起图标（紧凑标题线 + 向上箭头）。 */
    val DigestCollapse: ImageVector by lazy {
        ImageVector.Builder("HiTopBar.DigestCollapse", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(4f, 6.5f); horizontalLineTo(20f)
                moveTo(4f, 12f); horizontalLineTo(14f)
                moveTo(4f, 17.5f); horizontalLineTo(20f)
                moveTo(17f, 13.2f); lineTo(19f, 11.2f); lineTo(21f, 13.2f)
            }
        }.build()
    }

    /** 从标签行模式切换为侧边栏模式的专属图标（显著区分于 `☰` 抽屉菜单）。 */
    val SwitchToSidebar: ImageVector by lazy {
        ImageVector.Builder("HiTopBar.SwitchToSidebar", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(5.5f, 4f); horizontalLineTo(18.5f); arcTo(2.5f, 2.5f, 0f, false, true, 21f, 6.5f)
                verticalLineTo(17.5f); arcTo(2.5f, 2.5f, 0f, false, true, 18.5f, 20f); horizontalLineTo(5.5f)
                arcTo(2.5f, 2.5f, 0f, false, true, 3f, 17.5f); verticalLineTo(6.5f); arcTo(2.5f, 2.5f, 0f, false, true, 5.5f, 4f); close()
                moveTo(9f, 4f); verticalLineTo(20f)
            }
            path(fill = SolidColor(Color.Black)) {
                moveTo(5.5f, 4f); horizontalLineTo(9f); verticalLineTo(20f); horizontalLineTo(5.5f)
                arcTo(2.5f, 2.5f, 0f, false, true, 3f, 17.5f); verticalLineTo(6.5f)
                arcTo(2.5f, 2.5f, 0f, false, true, 5.5f, 4f); close()
            }
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(13f, 9.5f); lineTo(15.5f, 12f); lineTo(13f, 14.5f)
            }
        }.build()
    }

    /** 横屏三栏紧凑切换图标。 */
    val ThreePane: ImageVector by lazy {
        ImageVector.Builder("HiTopBar.ThreePane", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(5f, 4.5f); horizontalLineTo(19f); arcTo(2f, 2f, 0f, false, true, 21f, 6.5f)
                verticalLineTo(17.5f); arcTo(2f, 2f, 0f, false, true, 19f, 19.5f); horizontalLineTo(5f)
                arcTo(2f, 2f, 0f, false, true, 3f, 17.5f); verticalLineTo(6.5f); arcTo(2f, 2f, 0f, false, true, 5f, 4.5f); close()
                moveTo(8.5f, 4.5f); verticalLineTo(19.5f)
                moveTo(14f, 4.5f); verticalLineTo(19.5f)
            }
        }.build()
    }
}
