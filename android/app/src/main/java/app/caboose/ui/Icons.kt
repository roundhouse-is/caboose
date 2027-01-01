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
    /** [Chat] in dashes: a chat that does not last. */
    val ChatTemp = ic("chattemp", "M3 6V4h2.5M11 4h2M18.5 4H21v2M21 10.5v0.01M21 15v2h-2.5M14 17h0.01M10 17H9l-5 4v-4H3v-2M3 10.5v0.01")
    val Doc = ic("doc", "M5 3h9l5 5v13H5zM14 3v5h5M8 13h8M8 17h5")
    val Bill = ic("bill", "M5 3h14v18l-3.5-2-3.5 2-3.5-2L5 21zM9 8h6M9 12h6")
    val Share = ic("share", "M12 15V4M8 8l4-4 4 4M5 13v7h14v-7")
    val Library = ic("lib", "M4 4h4v16H4zM10 4h4v16h-4zM17 5l4 1-3 14-4-1z")
    val Mic = ic("mic", "M9 3h6v12H9zM5 11a7 7 0 0 0 14 0M12 18v3")
    /** Talking with Caboose. [Mic] alone writes down what is said. */
    val Wave = ic("wave", "M4 10v4M8 7v10M12 4v16M16 8v8M20 10v4")
    val MicOff = ic("micoff", "M9 3h6v12H9zM5 11a7 7 0 0 0 14 0M12 18v3M3 3l18 18")
    val Clock = ic("clock", "M12 3a9 9 0 1 0 0.01 0zM12 7v5l3 2")
    val Tool = ic("tool", "M14 6l4 4-9 9-5 1 1-5zM13 7l-2-2 3-2 5 5-2 3")
    val Plus = ic("plus", "M12 5v14M5 12h14")
    val Minus = ic("minus", "M5 12h14")
    val Send = ic("send", "M12 20V5M5 12l7-7 7 7")
    val Down = ic("down", "M12 4v15M5 12l7 7 7-7")
    val Search = ic("search", "M10 4a6 6 0 1 0 0.01 0zM15 15l6 6")
    val Menu = ic("menu", "M4 7h16M4 12h16M4 17h10")
    val Back = ic("back", "M19 12H5M11 5l-7 7 7 7")
    val Close = ic("close", "M6 6l12 12M18 6L6 18")
    val Camera = ic("camera", "M3 8h4l2-3h6l2 3h4v11H3zM12 10a3.5 3.5 0 1 0 0.01 0z")
    val Cam = ic("cam", "M3 7h13v10H3zM16 11l5-3v8l-5-3")
    val Stop = ic("stop", "M6 6h12v12H6z")
    val Gear = ic("gear", "M9.6 5.6L10.2 2.6L13.8 2.6L14.4 5.6L16.3 6.7L19.3 5.7L21.1 8.8L18.7 10.9L18.7 13.1L21.1 15.2L19.3 18.3L16.3 17.3L14.4 18.4L13.8 21.4L10.2 21.4L9.6 18.4L7.7 17.3L4.7 18.3L2.9 15.2L5.3 13.1L5.3 10.9L2.9 8.8L4.7 5.7L7.7 6.7zM12 9.4a2.6 2.6 0 1 0 0.01 0z")
    val Palette = ic("palette", "M12 3a9 9 0 1 0 0 18c2 0 2-1.5 1.5-2.7C13 17 14 15.500 15.500 15.500H18a3 3 0 0 0 3-3C21 7 17 3 12 3zM8 11v0.01M11 7.500v0.01M16 8.500v0.01")
    val Image = ic("image", "M3 4h18v16H3zM8 8a2 2 0 1 0 0.01 0zM3 18l6-5 4 3 3-3 5 5")
    val Speaker = ic("speaker", "M4 9h4l5-4v14l-5-4H4zM17 8a5 5 0 0 1 0 8")
    val Trash = ic("trash", "M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13")
    val Check = ic("check", "M4 12l5 5L20 6")
    val Pin = ic("pin", "M9 3h6l-1 7 3 3H7l3-3zM12 13v8")
    val Lock = ic("lock", "M5 11h14v10H5zM8 11V7a4 4 0 0 1 8 0v4")
    val Edit = ic("edit", "M4 20l1-5L16 4l4 4L9 19zM13 7l4 4")
    val Copy = ic("copy", "M8 8h12v12H8zM4 4h12v2M4 4v12h2")
    val Phone = ic("phone", "M5 4h4l2 5-3 2a11 11 0 0 0 5 5l2-3 5 2v4a2 2 0 0 1-2 2A17 17 0 0 1 3 6a2 2 0 0 1 2-2z")
    val Place = ic("place", "M12 21s-7-6-7-11a7 7 0 0 1 14 0c0 5-7 11-7 11zM12 8a2 2 0 1 0 0.01 0z")
    val Mail = ic("mail", "M3 6h18v12H3zM3 6l9 7 9-7")
    val Calendar = ic("calendar", "M4 6h16v14H4zM4 10h16M8 3v5M16 3v5")
    val SelectText = ic("select-text", "M5 5v14M19 5v14M9 12h6")
    val Chevron = ic("chev", "M9 5l7 7-7 7")
    /** The sky of a forecast. Decoration only: the words beside them say the same. */
    val Sun = ic("sun", "M12 8a4 4 0 1 0 0.01 0M12 2v2M12 20v2M2 12h2M20 12h2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4")
    val Moon = ic("moon", "M20 14.5A8 8 0 0 1 9.5 4 8 8 0 1 0 20 14.5z")
    val Cloud = ic("cloud", "M7 18h10a4 4 0 0 0 0-8 6 6 0 0 0-11.5 1.5A3.3 3.3 0 0 0 7 18z")
    val Rain = ic("rain", "M7 15h10a4 4 0 0 0 0-8 6 6 0 0 0-11.5 1.5A3.3 3.3 0 0 0 7 15zM8 18l-1 3M12 18l-1 3M16 18l-1 3")
    val Snow = ic("snow", "M7 15h10a4 4 0 0 0 0-8 6 6 0 0 0-11.5 1.5A3.3 3.3 0 0 0 7 15zM8 19v0.01M12 21v0.01M16 19v0.01")
    val Thunder = ic("thunder", "M7 14h10a4 4 0 0 0 0-8 6 6 0 0 0-11.5 1.5A3.3 3.3 0 0 0 7 14zM12 14l-2 4h4l-2 4")
    val Fog = ic("fog", "M4 9h16M6 13h12M4 17h16")
    val Refresh = ic("refresh", "M20 5v6h-6M4 19v-6h6M5.5 9A8 8 0 0 1 20 11M18.5 15A8 8 0 0 1 4 13")
    val Play = ic("play", "M7 4l13 8-13 8z")
    val Pause = ic("pause", "M7 5h3v14H7zM14 5h3v14h-3z")
    val More = ic("more", "M12 5v0.01M12 12v0.01M12 19v0.01")
    val Warn = ic("warn", "M12 3l10 18H2zM12 9v5M12 17v0.01")
    val Panel = ic("panel", "M3 4h18v16H3zM15 4v16")
    val Attach = ic("attach", "M20 11l-8 8a5 5 0 0 1-7-7l9-9a3.5 3.5 0 0 1 5 5l-9 9a2 2 0 0 1-3-3l8-8")
    val Pill = ic("pill", "M7 8a5 5 0 0 1 10 0v8a5 5 0 0 1-10 0zM7 12h10")
    val Clinic = ic("clinic", "M4 4h16v16H4zM12 8v8M8 12h8")
    val Person = ic("person", "M12 3a4 4 0 1 0 0.01 0zM4 21a8 8 0 0 1 16 0")
    val Tag = ic("tag", "M4 4h8l8 8-8 8-8-8zM8 8v0.01")
    val Bag = ic("bag", "M3 8h18v12H3zM9 8V4h6v4M3 13h18")
    val Gift = ic("gift", "M3 7h18v4H3zM5 11h14v9H5zM12 7v13M8 3l4 4 4-4")
    val Coin = ic("coin", "M12 3a9 9 0 1 0 0.01 0zM15 9a4 4 0 1 0 0 6M7 12h6")
    val Plug = ic("plug", "M9 3v5M15 3v5M6 8h12v4a6 6 0 0 1-12 0zM12 18v3")
    val Info = ic("info", "M12 3a9 9 0 1 0 0.01 0zM12 11v5M12 8v0.01")
}
