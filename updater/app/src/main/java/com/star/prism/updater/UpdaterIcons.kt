package com.star.prism.updater

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object UpdaterIcons {
    val Refresh: ImageVector by lazy {
        vector("Refresh") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(21f, 12f)
                arcTo(9f, 9f, 0f, false, true, 6.4f, 19.1f)
                moveTo(3f, 12f)
                arcTo(9f, 9f, 0f, false, true, 17.6f, 4.9f)
                moveTo(21f, 3f)
                verticalLineTo(8f)
                horizontalLineTo(16f)
                moveTo(3f, 21f)
                verticalLineTo(16f)
                horizontalLineTo(8f)
            }
        }
    }

    val Settings: ImageVector by lazy {
        vector("Settings") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 15f)
                arcTo(3f, 3f, 0f, true, false, 12f, 9f)
                arcTo(3f, 3f, 0f, true, false, 12f, 15f)
                moveTo(19.4f, 15f)
                lineTo(21f, 16.2f)
                lineTo(19.2f, 19.3f)
                lineTo(17.3f, 18.6f)
                lineTo(15.8f, 19.5f)
                lineTo(15.4f, 21.5f)
                horizontalLineTo(11.8f)
                lineTo(11.4f, 19.5f)
                lineTo(9.9f, 18.6f)
                lineTo(8f, 19.3f)
                lineTo(6.2f, 16.2f)
                lineTo(7.8f, 15f)
                verticalLineTo(13f)
                lineTo(6.2f, 11.8f)
                lineTo(8f, 8.7f)
                lineTo(9.9f, 9.4f)
                lineTo(11.4f, 8.5f)
                lineTo(11.8f, 6.5f)
                horizontalLineTo(15.4f)
                lineTo(15.8f, 8.5f)
                lineTo(17.3f, 9.4f)
                lineTo(19.2f, 8.7f)
                lineTo(21f, 11.8f)
                lineTo(19.4f, 13f)
                close()
            }
        }
    }

    val Bolt: ImageVector by lazy {
        vector("Bolt") {
            path(fill = SolidColor(Color.White), pathFillType = PathFillType.NonZero) {
                moveTo(13f, 2f)
                lineTo(4f, 14f)
                horizontalLineTo(11f)
                lineTo(10f, 22f)
                lineTo(20f, 10f)
                horizontalLineTo(13f)
                close()
            }
        }
    }

    val Download: ImageVector by lazy {
        vector("Download") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 3f)
                verticalLineTo(15f)
                moveTo(7f, 10f)
                lineTo(12f, 15f)
                lineTo(17f, 10f)
                moveTo(4f, 17f)
                verticalLineTo(20f)
                horizontalLineTo(20f)
                verticalLineTo(17f)
            }
        }
    }

    val CheckCircle: ImageVector by lazy {
        vector("CheckCircle") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(21f, 12f)
                arcTo(9f, 9f, 0f, true, true, 3f, 12f)
                arcTo(9f, 9f, 0f, true, true, 21f, 12f)
                moveTo(8.5f, 12.2f)
                lineTo(11f, 14.7f)
                lineTo(16f, 9.5f)
            }
        }
    }

    val AlertCircle: ImageVector by lazy {
        vector("AlertCircle") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(21f, 12f)
                arcTo(9f, 9f, 0f, true, true, 3f, 12f)
                arcTo(9f, 9f, 0f, true, true, 21f, 12f)
                moveTo(12f, 8f)
                verticalLineTo(13f)
                moveTo(12f, 16.5f)
                verticalLineTo(16.6f)
            }
        }
    }

    val Key: ImageVector by lazy {
        vector("Key") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(14f, 10f)
                arcTo(4.5f, 4.5f, 0f, true, true, 5f, 10f)
                arcTo(4.5f, 4.5f, 0f, true, true, 14f, 10f)
                moveTo(13.5f, 11.5f)
                lineTo(21f, 19f)
                moveTo(18f, 16f)
                lineTo(20f, 14f)
                moveTo(19.5f, 17.5f)
                lineTo(21.5f, 15.5f)
            }
        }
    }

    val Play: ImageVector by lazy {
        vector("Play") {
            path(fill = SolidColor(Color.White)) {
                moveTo(8f, 5f)
                verticalLineTo(19f)
                lineTo(19f, 12f)
                close()
            }
        }
    }

    val OpenLink: ImageVector by lazy {
        vector("OpenLink") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(14f, 4f)
                horizontalLineTo(20f)
                verticalLineTo(10f)
                moveTo(10f, 14f)
                lineTo(20f, 4f)
                moveTo(18f, 14f)
                verticalLineTo(19f)
                horizontalLineTo(5f)
                verticalLineTo(6f)
                horizontalLineTo(10f)
            }
        }
    }

    private fun vector(name: String, block: ImageVector.Builder.() -> Unit): ImageVector {
        return ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply(block).build()
    }
}
