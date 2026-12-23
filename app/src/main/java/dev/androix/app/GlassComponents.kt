package dev.androix.app

import android.os.Build
import android.graphics.RuntimeShader
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp

internal fun deskBorder(glass: Boolean): BorderStroke? = if (!glass) null else BorderStroke(
    .8.dp, Brush.linearGradient(listOf(Color.White.copy(.19f), Color.White.copy(.04f), Color.White.copy(.09f))))

internal fun Modifier.deskSheen(glass: Boolean): Modifier = if (!glass) this else
    background(Brush.linearGradient(listOf(Color.White.copy(.036f), Color.Transparent)))

/** Samples the scrolling UI behind the dock. Labels are drawn above the optical layer. */
@Composable
fun GlassDock(source: GraphicsLayer, sourceOrigin: Offset, reduced: Boolean, content: @Composable () -> Unit) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val shader = remember(reduced) {
        if (!reduced && Build.VERSION.SDK_INT >= 33) RuntimeShader("""
            uniform shader content;
            uniform float2 size;
            half4 main(float2 p) {
                float2 c = size * 0.5;
                float r = min(c.y, 42.0);
                float2 q = abs(p-c) - (c-r);
                float d = length(max(q, 0.0)) + min(max(q.x,q.y),0.0) - r;
                float edge = clamp(1.0 + d/24.0, 0.0, 1.0);
                float2 normal = normalize((p-c) / max(c, float2(1.0)) + float2(0.0001));
                float2 uv = p - normal * edge * edge * 9.0;
                half4 color = content.eval(uv);
                color.r = content.eval(uv + normal * edge * 1.2).r;
                color.b = content.eval(uv - normal * edge * 1.2).b;
                return color;
            }
        """.trimIndent()) else null
    }
    val effect = remember(shader, reduced) {
        if (reduced) null
        else if (Build.VERSION.SDK_INT >= 33 && shader != null) android.graphics.RenderEffect.createChainEffect(
            android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "content"),
            android.graphics.RenderEffect.createBlurEffect(8f, 8f, android.graphics.Shader.TileMode.CLAMP)
        ).asComposeRenderEffect()
        else if (Build.VERSION.SDK_INT >= 31) BlurEffect(12f, 12f, TileMode.Clamp) else null
    }
    val shape = RoundedCornerShape(36.dp)
    Box(Modifier.fillMaxWidth().clip(shape)
        .border(BorderStroke(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = .32f), Color.White.copy(alpha = .06f), Color.White.copy(alpha = .18f)))), shape)
        .onGloballyPositioned { origin = it.positionInRoot() - sourceOrigin }) {
        if (!reduced && Build.VERSION.SDK_INT >= 31) Box(Modifier.matchParentSize()
            .onSizeChanged { if (Build.VERSION.SDK_INT >= 33) shader?.setFloatUniform("size", it.width.toFloat(), it.height.toFloat()) }
            .graphicsLayer { renderEffect = effect; compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent { translate(-origin.x, -origin.y) { drawLayer(source) } })
        Box(Modifier.matchParentSize().background(if (reduced) Color(0xFF202024) else Color(0xFF202024).copy(alpha = .72f)))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.White.copy(alpha = .09f), Color.Transparent, Color.White.copy(alpha = .025f)))))
        content()
    }
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier, shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = .9f),
        border = BorderStroke(.7.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = .17f), Color.White.copy(alpha = .025f), Color.White.copy(alpha = .08f))))) {
        Column(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color.White.copy(alpha = .035f), Color.Transparent))).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
    }
}
