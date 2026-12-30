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
    val ReadLater by lazy { bookmark(false) }
    val ReadLaterFilled by lazy { bookmark(true) }
    private fun bookmark(filled: Boolean) = ImageVector.Builder("ReadLater$filled", 24.dp, 24.dp, 24f, 24f).apply {
        path(
            fill = if (filled) SolidColor(Color.Black) else null,
            stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f, strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(6f, 5f); quadTo(6f, 3f, 8f, 3f); horizontalLineTo(16f); quadTo(18f, 3f, 18f, 5f)
            verticalLineTo(21f); lineTo(12f, 17f); lineTo(6f, 21f); close()
        }
        if (!filled) path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Round) {
            moveTo(12f, 7f); verticalLineTo(13f); moveTo(9.5f, 10.5f); lineTo(12f, 13f); lineTo(14.5f, 10.5f)
        }
    }.build()


    val FilterList: ImageVector by lazy {
        ImageVector.Builder("HiTopBar.FilterList", 24.dp, 24.dp, 24f, 24f).apply {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4f, 6f); horizontalLineTo(20f)
                moveTo(7f, 12f); horizontalLineTo(17f)
                moveTo(10f, 18f); horizontalLineTo(14f)
            }
        }.build()
    }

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

    /** 实用小技巧提示灯泡图标。 */
    val Lightbulb: ImageVector by lazy {
        ImageVector.Builder("HiTopBar.Lightbulb", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(9f, 18f); horizontalLineTo(15f)
                moveTo(10f, 21f); horizontalLineTo(14f)
                moveTo(12f, 3f)
                curveTo(8.4f, 3f, 5.5f, 5.9f, 5.5f, 9.5f)
                curveTo(5.5f, 11.7f, 6.6f, 13.7f, 8.3f, 14.9f)
                curveTo(8.8f, 15.2f, 9.1f, 15.7f, 9.2f, 16.3f)
                lineTo(9.3f, 16.8f)
                horizontalLineTo(14.7f)
                lineTo(14.8f, 16.3f)
                curveTo(14.9f, 15.7f, 15.2f, 15.2f, 15.7f, 14.9f)
                curveTo(17.4f, 13.7f, 18.5f, 11.7f, 18.5f, 9.5f)
                curveTo(18.5f, 5.9f, 15.6f, 3f, 12f, 3f)
                close()
            }
        }.build()
    }

    val FavoriteOutline: ImageVector by lazy {
        ImageVector.Builder("HiTopBar.FavoriteOutline", 24.dp, 24.dp, 24f, 24f).apply {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(12f, 3.8f); lineTo(14.6f, 9.1f); lineTo(20.4f, 9.9f)
                lineTo(16.2f, 14f); lineTo(17.2f, 19.8f); lineTo(12f, 17f)
                lineTo(6.8f, 19.8f); lineTo(7.8f, 14f); lineTo(3.6f, 9.9f)
                lineTo(9.4f, 9.1f); close()
            }
        }.build()
    }

    /** 关注帖子（空心爱心）。 */
    val Attention: ImageVector by lazy {
        ImageVector.Builder("HiTopBar.Attention", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 19.2f); curveTo(12f, 19.2f, 4.5f, 14.5f, 4.5f, 9.1f)
                curveTo(4.5f, 6.5f, 6.5f, 4.8f, 8.8f, 4.8f)
                curveTo(10.3f, 4.8f, 11.4f, 5.6f, 12f, 6.6f)
                curveTo(12.6f, 5.6f, 13.7f, 4.8f, 15.2f, 4.8f)
                curveTo(17.5f, 4.8f, 19.5f, 6.5f, 19.5f, 9.1f)
                curveTo(19.5f, 14.5f, 12f, 19.2f, 12f, 19.2f); close()
            }
        }.build()
    }

    /** 已关注帖子（实心爱心）。 */
    val AttentionFilled: ImageVector by lazy {
        ImageVector.Builder("HiTopBar.AttentionFilled", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 19.5f); curveTo(12f, 19.5f, 4.2f, 14.6f, 4.2f, 9.1f)
                curveTo(4.2f, 6.4f, 6.3f, 4.5f, 8.8f, 4.5f)
                curveTo(10.4f, 4.5f, 11.4f, 5.4f, 12f, 6.4f)
                curveTo(12.6f, 5.4f, 13.6f, 4.5f, 15.2f, 4.5f)
                curveTo(17.7f, 4.5f, 19.8f, 6.4f, 19.8f, 9.1f)
                curveTo(19.8f, 14.6f, 12f, 19.5f, 12f, 19.5f); close()
            }
        }.build()
    }
}
