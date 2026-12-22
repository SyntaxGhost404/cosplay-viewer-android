package dev.trinitymoin.cosplay

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

// The incoming and outgoing shoulders
// have zero curvature at the straight edge. The middle cubic follows a
// 36 degree arc. Coefficients are normalized to one radius at 60% smoothing.
@Immutable
data class Smooth(val radius: Dp, val sheet: Boolean = false) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = size.width
        val h = size.height
        val r = with(density) { radius.toPx() }.coerceIn(0f, minOf(w, h) / 3.2f)
        val p = Path()
        fun corner(x: Float, y: Float) {
            fun cubic(a: Float, b: Float, c: Float, d: Float, e: Float, f: Float) {
                p.relativeCubicTo(
                    (a*x - b*y)*r, (a*y + b*x)*r, (c*x - d*y)*r,
                    (c*y + d*x)*r, (e*x - f*y)*r, (e*y + f*x)*r
                )
            }
            cubic(.560053f, 0f, .840079f, 0f, 1.05399f, .108994f)
            cubic(.188162f, .095873f, .341143f, .248854f, .437016f, .437016f)
            cubic(.108994f, .213912f, .108994f, .493938f, .108994f, 1.05399f)
        }
        val reach = 1.6f * r
        p.moveTo(reach, 0f)
        p.lineTo(w - reach, 0f)
        corner(1f, 0f)
        if (sheet) {
            p.lineTo(w, h)
            p.lineTo(0f, h)
        } else {
            p.lineTo(w, h - reach)
            corner(0f, 1f)
            p.lineTo(reach, h)
            corner(-1f, 0f)
        }
        p.lineTo(0f, reach)
        corner(0f, -1f)
        p.close()
        return Outline.Generic(p)
    }
}

enum class Art(data: String, val solid: Boolean = false) {
    Albums("M7.5 6.5H18A2.5 2.5 0 0 1 20.5 9V17.5A2.5 2.5 0 0 1 18 20H7.5A2.5 2.5 0 0 1 5 17.5V9A2.5 2.5 0 0 1 7.5 6.5Z M3 14V6.5A3 3 0 0 1 6 3.5H16 M5.5 16l4-4 4 4 2.5-2.5 4 4 M15 10h.1"),
    Film("M5.5 4.5H18.5Q21 4.5 21 7V17Q21 19.5 18.5 19.5H5.5Q3 19.5 3 17V7Q3 4.5 5.5 4.5ZM10 8.7L15.5 12 10 15.3Z"),
    Grid("M4 4H10V10H4Z M14 4H20V10H14Z M4 14H10V20H4Z M14 14H20V20H14Z"),
    ListView("M4 4H9V9H4Z M4 15H9V20H4Z M13 5H20 M13 8.5H17 M13 15.5H20 M13 19H17"),
    Stack("M4 4Q4 3 5 3H14Q15 3 15 4V17Q15 18 14 18H5Q4 18 4 17Z M8 21H17Q20 21 20 18V7"),
    Tune("M3 7H11 M15 7H21 M3 17H7 M11 17H21 M11 5Q11 4 12 4H14Q15 4 15 5V9Q15 10 14 10H12Q11 10 11 9Z M7 15Q7 14 8 14H10Q11 14 11 15V19Q11 20 10 20H8Q7 20 7 19Z"),
    System("M4 5H20Q21 5 21 6V16Q21 17 20 17H4Q3 17 3 16V6Q3 5 4 5Z M9 21H15 M12 17V21"),
    Light("M12 2V4 M12 20V22 M2 12H4 M20 12H22 M5 5L6.5 6.5 M17.5 17.5L19 19 M5 19L6.5 17.5 M17.5 6.5L19 5 M12 7.5A4.5 4.5 0 1 1 12 16.5A4.5 4.5 0 1 1 12 7.5"),
    Dark("M20.5 14A9 9 0 1 1 10 3.5A8.5 8.5 0 0 0 20.5 14Z"),
    More("M5 12h.8 M11.6 12h.8 M18.2 12h.8"),
    Share("M12 14V3 M7.5 7.5L12 3l4.5 4.5 M7 10H5Q4 10 4 12V19Q4 21 6 21H18Q20 21 20 19V12Q20 10 19 10H17"),
    Clipboard("M9 5H6Q4.5 5 4.5 7V18.5Q4.5 21 7 21H17Q19.5 21 19.5 18.5V7Q19.5 5 17.5 5H15 M9 3H15V7H9Z M9 12H15 M9 16H13"),
    Reader("M5 4H19V15H5Z M5 19H19 M5 22H14"),
    ForwardArrow("M4 12H20 M13.5 5.5L20 12l-6.5 6.5"),
    History("M4 11A8 8 0 1 1 6 17.5 M3 6v5h5 M12 7.5V12l3 2"),
    Search("M10.5 4.5a6 6 0 1 0 0 12a6 6 0 0 0 0-12Z M19.5 19.5l-4.75-4.75"),
    Close("M6.5 6.5l11 11 M17.5 6.5l-11 11"),
    Back("M14.5 5.5 8 12l6.5 6.5"),
    Sort("M4.5 7h15 M7.5 12h9 M10.5 17h3"),
    Bookmark("M5.5 6.5a2.5 2.5 0 0 1 2.5-2.5h8a2.5 2.5 0 0 1 2.5 2.5v13.1a.55 .55 0 0 1 -.84 .47L12 16.5l-5.66 3.57a.55 .55 0 0 1 -.84 -.47Z"),
    Copy("M8.5 11a2.5 2.5 0 0 1 2.5-2.5h6.5A2.5 2.5 0 0 1 20 11v6.5a2.5 2.5 0 0 1-2.5 2.5H11a2.5 2.5 0 0 1-2.5-2.5Z M4 15V6.5A2.5 2.5 0 0 1 6.5 4H15"),
    Check("M5.5 12.5l4.25 4.25L18.5 8"),
    Down("M7 10l5 5 5-5"),
    Retry("M19 12a7 7 0 1 1-2.05-4.95 M19 5v4.5h-4.5"),
    Photo("M5 5.5h14v13H5Z M5 15.5l4-4 3 3 2.5-2.5 4.5 4.5 M15 9.25h.01"),
    Missing("M5 5.5h14v13H5Z M5 5.5l14 13"),
    Up("M12 18.5V6 M6.5 11.5 12 6l5.5 5.5"),
    Saved("M5.5 6.5Q5.5 4 8 4H16Q18.5 4 18.5 6.5V20L12 16.5 5.5 20Z", true),
    Next("M9.5 5.5L16 12L9.5 18.5"),
    Play("M6.8 4.8Q6.8 3.8 7.8 4.4L19.2 11.3Q20.4 12 19.2 12.7L7.8 19.6Q6.8 20.2 6.8 19.2Z", true),
    Pause("M6.5 5H10V19H6.5Z M14 5H17.5V19H14Z", true),
    External("M14 4H20V10 M20 4L10 14 M10 5H6Q4 5 4 7V18Q4 20 6 20H17Q19 20 19 18V14"),
    Expand("M4 9V4H9 M15 4H20V9 M20 15V20H15 M9 20H4V15"),
    Collapse("M4 9H9V4 M15 4V9H20 M20 15H15V20 M9 20V15H4"),
    Rewind("M9 3L5 7L9 11 M5 7H14A6 6 0 1 1 8 15"),
    Forward("M15 3L19 7L15 11 M19 7H10A6 6 0 1 0 16 15"),
    Link("M13 7L15 5A4 4 0 0 1 21 11L17 15Q14 18 11 15 M11 17L9 19A4 4 0 0 1 3 13L7 9Q10 6 13 9 M9 15L15 9"),
    Files("M3 7V6Q3 4 5 4H9L11.5 7H19Q21 7 21 9V17Q21 20 18 20H6Q3 20 3 17ZM3 10H21"),
    Export("M12 15V3 M7.5 7.5L12 3l4.5 4.5 M4 14V18Q4 20 6 20H18Q20 20 20 18V14"),
    Download("M12 3V14 M7.5 9.5L12 14L16.5 9.5 M4 15V18Q4 21 7 21H17Q20 21 20 18V15"),
    Import("M12 3V15 M7.5 10.5L12 15l4.5-4.5 M4 14V18Q4 20 6 20H18Q20 20 20 18V14"),
    Note("M6 4H18Q20 4 20 6V18Q20 20 18 20H6Q4 20 4 18V6Q4 4 6 4Z M12 8V12.5 M12 16H12.01");

    val path = PathParser().parsePathString(data).toPath()
}

@Composable
fun Glyph(art: Art, color: Color = Ink, size: Dp = 22.dp) {
    Canvas(Modifier.size(size)) {
        scale(this.size.minDimension / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            if (art.solid) drawPath(art.path, color)
            drawPath(art.path, color, style = Stroke(
                width = if (art.solid) 1.1f else if (art == Art.More) 3f else 1.85f,
                cap = StrokeCap.Round, join = StrokeJoin.Round
            ))
        }
    }
}
