package app.caboose.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

private fun ic(name: String, vararg d: String): ImageVector {
    val b = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
    d.forEach { p ->
        b.addPath(PathParser().parsePathString(p).toNodes(), fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Square, strokeLineJoin = StrokeJoin.Miter)
    }
    return b.build()
}

object Ic {
    val Chat = ic("chat", "M3 4h18v13H9l-5 4v-4H3z")
    val Library = ic("lib", "M4 4h4v16H4zM10 4h4v16h-4zM17 5l4 1-3 14-4-1z")
    val Mic = ic("mic", "M9 3h6v12H9zM5 11a7 7 0 0 0 14 0M12 18v3")
    val MicOff = ic("micoff", "M9 3h6v12H9zM5 11a7 7 0 0 0 14 0M12 18v3M3 3l18 18")
    val Clock = ic("clock", "M12 3a9 9 0 1 0 0.01 0zM12 7v5l3 2")
    val Tool = ic("tool", "M14 6l4 4-9 9-5 1 1-5zM13 7l-2-2 3-2 5 5-2 3")
    val Plus = ic("plus", "M12 5v14M5 12h14")
    val Send = ic("send", "M12 20V5M5 12l7-7 7 7")
    val Search = ic("search", "M10 4a6 6 0 1 0 0.01 0zM15 15l6 6")
    val Menu = ic("menu", "M4 7h16M4 12h16M4 17h10")
    val Back = ic("back", "M19 12H5M11 5l-7 7 7 7")
    val Close = ic("close", "M6 6l12 12M18 6L6 18")
    val Cam = ic("cam", "M3 7h13v10H3zM16 11l5-3v8l-5-3")
    val Stop = ic("stop", "M6 6h12v12H6z")
    val Gear = ic("gear", "M12 9a3 3 0 1 0 0.01 0zM12 2v3M12 19v3M2 12h3M19 12h3M5 5l2 2M17 17l2 2M19 5l-2 2M7 17l-2 2")
    val Image = ic("image", "M3 4h18v16H3zM8 8a2 2 0 1 0 0.01 0zM3 18l6-5 4 3 3-3 5 5")
    val Speaker = ic("speaker", "M4 9h4l5-4v14l-5-4H4zM17 8a5 5 0 0 1 0 8")
    val Trash = ic("trash", "M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13")
    val Check = ic("check", "M4 12l5 5L20 6")
    val Pin = ic("pin", "M9 3h6l-1 7 3 3H7l3-3zM12 13v8")
    val Lock = ic("lock", "M5 11h14v10H5zM8 11V7a4 4 0 0 1 8 0v4")
    val Copy = ic("copy", "M8 8h12v12H8zM4 4h12v2M4 4v12h2")
    val Chevron = ic("chev", "M9 5l7 7-7 7")
    val Refresh = ic("refresh", "M20 5v6h-6M4 19v-6h6M5.5 9A8 8 0 0 1 20 11M18.5 15A8 8 0 0 1 4 13")
    val Play = ic("play", "M7 4l13 8-13 8z")
    val Attach = ic("attach", "M20 11l-8 8a5 5 0 0 1-7-7l9-9a3.5 3.5 0 0 1 5 5l-9 9a2 2 0 0 1-3-3l8-8")
}
