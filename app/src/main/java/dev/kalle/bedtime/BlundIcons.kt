package dev.kalle.bedtime

import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

enum class Glyph(val data: String) {
    Play("M8,5 L19,12 L8,19 Z"),
    Pause("M6,5 H10 V19 H6 Z M14,5 H18 V19 H14 Z"),
    Next("M5,5 L15,12 L5,19 Z M16,5 H19 V19 H16 Z"),
    Previous("M19,5 L9,12 L19,19 Z M5,5 H8 V19 H5 Z"),
    Undo("M12.5,8 C9.85,8 7.45,8.99 5.6,10.6 L2,7 V16 H11 L7.38,12.38 C8.77,11.22 10.54,10.5 12.5,10.5 C16.04,10.5 19.05,12.81 20.1,16 L22.47,15.22 C21.08,10.99 17.15,8 12.5,8 Z"),
    Restart("M6,4 V8 A8,8 0,1 1,4 14 H6 A6,6 0,1 0,8 9 H12 V11 H4 V4 Z"),
    Down("M5,8 L12,15 L19,8 L20.5,9.5 L12,18 L3.5,9.5 Z"),
    Back("M14,4 L6,12 L14,20 L15.5,18.5 L9,12 L15.5,5.5 Z"),
    Add("M11,4 H13 V11 H20 V13 H13 V20 H11 V13 H4 V11 H11 Z"),
    More("M10,4 A2,2 0,1 0,14 4 A2,2 0,1 0,10 4 M10,12 A2,2 0,1 0,14 12 A2,2 0,1 0,10 12 M10,20 A2,2 0,1 0,14 20 A2,2 0,1 0,10 20"),
    List("M4,5 H7 V8 H4 Z M10,5 H20 V8 H10 Z M4,11 H7 V14 H4 Z M10,11 H20 V14 H10 Z M4,17 H7 V20 H4 Z M10,17 H20 V20 H10 Z"),
    Settings("M4,6 H20 V8 H4 Z M4,16 H20 V18 H4 Z M7,3 H10 V11 H7 Z M14,13 H17 V21 H14 Z"),
    Sleep("M5,2 L1,6 L2.5,7.5 L6.5,3.5 Z M19,2 L23,6 L21.5,7.5 L17.5,3.5 Z M12,4 A9,9 0,1 0,12 22 A9,9 0,1 0,12 4 M12,6 A7,7 0,1 1,12 20 A7,7 0,1 1,12 6 M9,9 H15 V11 L11.5,15 H15 V17 H9 V15 L12.5,11 H9 Z"),
    Clock("M12,2 A10,10 0,1 0,12 22 A10,10 0,1 0,12 2 M12,4 A8,8 0,1 1,12 20 A8,8 0,1 1,12 4 M11,6 H13 V11.5 L17,14 L16,15.5 L11,12.5 Z"),
    Close("M6,4 L12,10 L18,4 L20,6 L14,12 L20,18 L18,20 L12,14 L6,20 L4,18 L10,12 L4,6 Z"),
    Image("M3,3 H21 V21 H3 Z M5,5 V19 H19 V5 Z M6,17 L10,12 L12,14 L15,10 L18,17 Z M7,9 A1.5,1.5 0,1 0,10 9 A1.5,1.5 0,1 0,7 9"),
    Copy("M3,3 H16 V5 H5 V16 H3 Z M8,8 H21 V21 H8 Z M10,10 V19 H19 V10 Z"),
    Motion("M7,3 H17 V21 H7 Z M9,5 V19 H15 V5 Z M3,6 H5 V18 H3 Z M19,6 H21 V18 H19 Z M0,9 H1.5 V15 H0 Z M22.5,9 H24 V15 H22.5 Z"),
    Volume("M3,9 H7 L12,4 V20 L7,15 H3 Z M15,7 C20,9 20,15 15,17 V14.5 C17,13 17,11 15,9.5 Z"),
    Edit("M4,16 L15,5 L19,9 L8,20 H4 Z M16,4 L18,2 L22,6 L20,8 Z"),
    Order("M4,4 H7 V15 H10 L5.5,21 L1,15 H4 Z M12,5 H22 V7 H12 Z M12,11 H20 V13 H12 Z M12,17 H18 V19 H12 Z"),
    Locate("M11,1 H13 V4 A8,8 0,0 1,20 11 H23 V13 H20 A8,8 0,0 1,13 20 V23 H11 V20 A8,8 0,0 1,4 13 H1 V11 H4 A8,8 0,0 1,11 4 Z M12,6 A6,6 0,1 0,12 18 A6,6 0,1 0,12 6 M12,9 A3,3 0,1 0,12 15 A3,3 0,1 0,12 9"),
    Tag("M3,3 H12 L22,13 L13,22 L3,12 Z M7,5 A2,2 0,1 0,7 9 A2,2 0,1 0,7 5");

    val vector: ImageVector by lazy {
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
            .addPath(PathParser().parsePathString(data).toNodes(), fill = SolidColor(Color.Black)).build()
    }
}

@Composable
fun GlyphIcon(glyph: Glyph, description: String?, modifier: Modifier = Modifier) {
    Icon(glyph.vector, description, modifier)
}

@Composable
fun GlyphButton(glyph: Glyph, description: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) { GlyphIcon(glyph, description) }
}
