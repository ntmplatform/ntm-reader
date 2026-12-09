package bg.krasimira.reader.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Icons drawn from the SVG paths in design/screens, tinted by the Icon composable. */
internal object LyraIcons {
    private fun circle(cx: Float, cy: Float, r: Float) = "M${cx - r} ${cy}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0"

    private fun icon(name: String, vararg paths: String, stroke: Float = 1.8f, filled: Boolean = false, size: Float = 24f) =
        ImageVector.Builder(name, 24.dp, 24.dp, size, size).apply {
            for (path in paths) {
                if (filled) addPath(addPathNodes(path), fill = SolidColor(Color.Black))
                else addPath(addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = stroke,
                    strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
            }
        }.build()

    val Library = icon("library", "M4 4h4v16H4zM10 4h4v16h-4zM16.5 5.2l3.6-1 3 14.6-3.6 1z")
    val Compass = icon("compass", circle(12f, 12f, 9f), "M15.5 8.5l-2 5-5 2 2-5z")
    val Tune = icon("tune", "M4 7h10M18 7h2M4 17h2M10 17h10", circle(16f, 7f, 2f), circle(8f, 17f, 2f))
    val File = icon("file", "M6 3h8l4 4v14H6z", "M14 3v4h4")
    val Share = icon("share", circle(18f, 5f, 2.5f), circle(6f, 12f, 2.5f), circle(18f, 19f, 2.5f), "M8.2 10.8l7.6-4.4M8.2 13.2l7.6 4.4")
    val Plus = icon("plus", "M12 5v14M5 12h14", stroke = 2f)
    val Folder = icon("folder", "M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z")
    val More = icon("more", circle(12f, 5f, 1.7f), circle(12f, 12f, 1.7f), circle(12f, 19f, 1.7f), filled = true)
    val Play = icon("play", "M8 5.5v13l11-6.5z", filled = true)
    val Pause = icon("pause", "M6 5h4v14H6zM14 5h4v14h-4z", filled = true)
    val ChevronDown = icon("down", "M6 9l6 6 6-6")
    val Back = icon("back", "M15 6l-6 6 6 6")
    val ChevronRight = icon("right", "M9 6l6 6-6 6")
    val PreviousChapter = icon("previous", "M18 6v12l-9-6z", "M5 6h2.2v12H5z", filled = true)
    val NextChapter = icon("next", "M6 6v12l9-6z", "M16.8 6H19v12h-2.2z", filled = true)
    val Replay = icon("replay", "M4 12a8 8 0 1 0 2.4-5.7", "M4 4v4h4", stroke = 1.6f)
    val Forward = icon("forward", "M20 12a8 8 0 1 1-2.4-5.7", "M20 4v4h-4", stroke = 1.6f)
    val Moon = icon("moon", "M20 14.5A8 8 0 0 1 9.5 4a8 8 0 1 0 10.5 10.5z")
    val Chapters = icon("chapters", "M9 6h11M9 12h11M9 18h11", circle(4.5f, 6f, 1f), circle(4.5f, 12f, 1f), circle(4.5f, 18f, 1f))
    val Voice = icon("voice", "M4 10v4M8 7v10M12 4v16M16 8v8M20 11v2")
    val Text = icon("text", "M4 6h16M4 10h16M4 14h10M4 18h7")
    val Search = icon("search", circle(11f, 11f, 6.5f), "M16 16l4.5 4.5")
    val Download = icon("download", "M12 4v11M7 10l5 5 5-5M5 20h14", stroke = 2f)
    val Delete = icon("delete", "M5 7h14M10 11v6M14 11v6M6.5 7l1 13h9l1-13M9.5 7V4h5v3")
    val Close = icon("close", "M6 6l12 12M18 6L6 18")
}
