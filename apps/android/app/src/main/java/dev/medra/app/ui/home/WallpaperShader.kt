package dev.medra.app.ui.home

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.medra.app.settings.WallpaperKind
import dev.medra.app.settings.WallpaperPreset
import dev.medra.app.settings.WallpaperSettings
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * The shader of assets/identity/wallpapers.html, in AGSL: one source with three kinds (0 curtains of light with simplex
 * noise, 1 a mesh of moving colour points, 2 domain-warped fbm "silk") and a film grain. [r] is the size in pixels, [t] the
 * time in seconds, [c0] the ground and [c1]..[c3] the lights. AGSL's origin is the top left, so y is turned over to match
 * the WebGL original.
 */
internal const val WALLPAPER_AGSL = """
uniform float2 r;
uniform float t;
uniform float grain;
uniform int kind;
uniform float3 c0;
uniform float3 c1;
uniform float3 c2;
uniform float3 c3;

float3 permute(float3 x) { return mod(((x * 34.0) + 1.0) * x, 289.0); }

float snoise(float2 v) {
  const float4 C = float4(0.211324865405187, 0.366025403784439, -0.577350269189626, 0.024390243902439);
  float2 i = floor(v + dot(v, C.yy));
  float2 x0 = v - i + dot(i, C.xx);
  float2 i1 = (x0.x > x0.y) ? float2(1.0, 0.0) : float2(0.0, 1.0);
  float4 x12 = x0.xyxy + C.xxzz;
  x12.xy -= i1;
  i = mod(i, 289.0);
  float3 p = permute(permute(i.y + float3(0.0, i1.y, 1.0)) + i.x + float3(0.0, i1.x, 1.0));
  float3 m = max(0.5 - float3(dot(x0, x0), dot(x12.xy, x12.xy), dot(x12.zw, x12.zw)), 0.0);
  m = m * m;
  m = m * m;
  float3 x = 2.0 * fract(p * C.www) - 1.0;
  float3 h = abs(x) - 0.5;
  float3 ox = floor(x + 0.5);
  float3 a0 = x - ox;
  m *= 1.79284291400159 - 0.85373472095314 * (a0 * a0 + h * h);
  float3 g;
  g.x = a0.x * x0.x + h.x * x0.y;
  g.yz = a0.yz * x12.xz + h.yz * x12.yw;
  return 130.0 * dot(m, g);
}

float fbm(float2 p) {
  float f = 0.0;
  float a = 0.5;
  for (int i = 0; i < 3; i++) { f += a * snoise(p); p *= 1.9; a *= 0.45; }
  return f;
}

float hash(float2 p) { return fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453); }

half4 main(float2 fragCoord) {
  float2 uv = float2(fragCoord.x / r.x, 1.0 - fragCoord.y / r.y);
  float3 col;
  if (kind == 0) {
    float y = 1.0 - uv.y;
    float n = snoise(float2(uv.x * 1.4 + t * 0.05, t * 0.11)) * 0.5 + 0.5;
    float h = 0.25 + n * 0.35;
    float d = y - h;
    float a = exp(-d * d * 7.0) * 0.85 + exp(-(y - h - 0.3) * (y - h - 0.3) * 3.5) * 0.35;
    a *= 0.88 + 0.12 * snoise(float2(uv.x * 2.5, t * 0.15));
    float3 ramp = mix(c1, c2, smoothstep(0.0, 1.0, uv.x + 0.35 * snoise(float2(uv.y * 1.3, t * 0.07))));
    ramp = mix(ramp, c3, smoothstep(0.55, 1.0, n) * 0.6);
    col = mix(c0, ramp, clamp(a, 0.0, 1.0));
  } else if (kind == 1) {
    float2 q = uv + 0.07 * float2(snoise(uv * 2.0 + t * 0.06), snoise(uv * 2.0 - t * 0.05));
    float2 p1 = 0.5 + float2(0.35 * sin(t * 0.11), 0.38 * cos(t * 0.09));
    float2 p2 = 0.5 + float2(0.36 * cos(t * 0.07 + 2.0), 0.34 * sin(t * 0.12 + 1.0));
    float2 p3 = 0.5 + float2(0.33 * sin(t * 0.13 + 4.0), 0.36 * cos(t * 0.08 + 3.0));
    float w0 = 0.35;
    float w1 = 1.0 / (pow(distance(q, p1), 2.2) + 0.02);
    float w2 = 1.0 / (pow(distance(q, p2), 2.2) + 0.02);
    float w3 = 1.0 / (pow(distance(q, p3), 2.2) + 0.02);
    col = (c0 * w0 * 6.0 + c1 * w1 + c2 * w2 + c3 * w3) / (w0 * 6.0 + w1 + w2 + w3);
  } else {
    float2 p = float2(uv.x, uv.y * r.y / r.x) * 0.45;
    float2 q = float2(fbm(p + t * 0.035), fbm(p + float2(5.2, 1.3) - t * 0.03));
    float f = fbm(p + 1.6 * q + t * 0.02);
    col = mix(c0, c1, smoothstep(-0.2, 0.6, f) * 0.85);
    col = mix(col, c2, smoothstep(0.1, 0.7, length(q)) * 0.8);
    col = mix(col, c3, smoothstep(0.2, 0.6, q.y) * 0.6);
    col = mix(c0, col, 0.8);
  }
  col += (hash(fragCoord + fract(t) * 37.0) - 0.5) * grain;
  return half4(half3(col), 1.0);
}
"""

/**
 * [preset] drawn to fill [modifier], in the dark or light colours. With [moving], its time runs on the frame clock, at
 * most [WallpaperSettings.fps] times a second and only while Medra is resumed; otherwise it is one still picture that is
 * never redrawn. [lowRes] works the shader out at [WallpaperSettings.resolution] of the pixels and stretches it (the home's
 * wallpaper); a small swatch is drawn at full resolution. Before Android 13 there is no runtime shader, so it is a still
 * gradient of the same colours.
 */
@Composable
internal fun ShaderWallpaper(preset: WallpaperPreset, dark: Boolean, settings: WallpaperSettings, moving: Boolean, lowRes: Boolean, modifier: Modifier = Modifier) {
  val colors = preset.colors(dark)
  if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
    Box(modifier.drawBehind { drawStillGradient(colors) })
    return
  }
  val time = remember(preset.id) { mutableFloatStateOf(preset.seed) }
  if (moving && settings.fps > 0) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, preset.id, settings.fps, settings.speed) {
      lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
        val gap = 1000L / settings.fps.coerceIn(1, 60)
        var last = withFrameMillis { it }
        while (true) {
          delay(gap)
          val now = withFrameMillis { it }
          // Frame time, so a pause (Medra in the background) does not jump the picture forward when it comes back.
          time.floatValue += ((now - last).coerceAtMost(gap * 3) / 1000f) * settings.speed
          last = now
        }
      }
    }
  }
  val scale = if (lowRes) settings.resolution.coerceIn(0.25f, 1f) else 1f
  Box(modifier.then(if (scale < 1f) Modifier.lowResolution(scale) else Modifier).then(shaderDraw(preset.kind, colors, settings.grain) { time.floatValue }))
}

/** Lays the content out at [scale] of the size and stretches its picture back, so it is drawn with fewer pixels. */
private fun Modifier.lowResolution(scale: Float): Modifier = layout { measurable, constraints ->
  val w = constraints.maxWidth
  val h = constraints.maxHeight
  val placeable = measurable.measure(Constraints.fixed((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1)))
  layout(w, h) {
    placeable.placeWithLayer(0, 0) {
      // Offscreen, the layer is drawn at its own small size and the stretch is done on the finished picture.
      compositingStrategy = CompositingStrategy.Offscreen
      transformOrigin = TransformOrigin(0f, 0f)
      scaleX = w / placeable.width.toFloat()
      scaleY = h / placeable.height.toFloat()
    }
  }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun shaderDraw(kind: WallpaperKind, colors: List<Long>, grain: Float, time: () -> Float): Modifier {
  val shader = remember { RuntimeShader(WALLPAPER_AGSL) }
  val brush = remember(shader) { ShaderBrush(shader) }
  return Modifier.drawBehind {
    shader.setFloatUniform("r", size.width, size.height)
    // Only the draw phase reads the time: a step of the motion redraws the wallpaper and composes nothing.
    shader.setFloatUniform("t", time())
    shader.setFloatUniform("grain", grain)
    shader.setIntUniform("kind", kind.code)
    colors.forEachIndexed { i, argb ->
      val c = Color(argb)
      shader.setFloatUniform("c$i", c.red, c.green, c.blue)
    }
    drawRect(brush)
  }
}

/** Before Android 13: the ground and three soft lights of the same colours, still. */
private fun DrawScope.drawStillGradient(colors: List<Long>) {
  drawRect(Color(colors[0]))
  val w = size.width
  val h = size.height
  listOf(Triple(0.3f, 0.2f, colors[1]), Triple(0.85f, 0.5f, colors[2]), Triple(0.25f, 0.85f, colors[3])).forEach { (x, y, argb) ->
    val c = Color(argb)
    val center = Offset(x * w, y * h)
    val radius = w * 0.8f
    withTransform({ scale(1f, 0.6f * h / w, pivot = center) }) {
      drawCircle(Brush.radialGradient(listOf(c.copy(alpha = 0.7f), c.copy(alpha = 0f)), center = center, radius = radius), radius, center)
    }
  }
}
