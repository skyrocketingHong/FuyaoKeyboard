package ing.fuyaoskyrocket.keyboard.input

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.view.View
import androidx.core.graphics.ColorUtils
import ing.fuyaoskyrocket.keyboard.utils.continuousRadius
import timber.log.Timber

/**
 * @param dark the panel theme. A light panel also gets a faint dark separation line, because
 * white rim light alone vanishes on a white page.
 * @param panelTone the panel's own color. The rim light borrows a little of it so warm and
 * tinted themes keep their hue instead of a fixed cool cyan.
 */
internal class FrostedGlassOverlayView(
    context: Context, private val corner: Float, strength: Float,
    dark: Boolean = true, panelTone: Int = Color.WHITE
) : View(context) {
    private val density = resources.displayMetrics.density
    private val optics = runCatching {
        RuntimeShader(EDGE).apply {
            setFloatUniform("pixel", density)
            setFloatUniform("strength", strength)
            setFloatUniform("dark", if (dark) 1f else 0f)
            val light = ColorUtils.blendARGB(Color.WHITE, panelTone, .14f)
            setFloatUniform("lightColor", Color.red(light) / 255f, Color.green(light) / 255f,
                Color.blue(light) / 255f)
        }
    }.onFailure { Timber.w(it, "Glass edge unavailable") }.getOrNull()
    private val paint = Paint().apply { shader = optics }
    private var extent = 0f

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        val radius = continuousRadius(width.toFloat(), height.toFloat(), corner)
        extent = radius + 16f * density
        optics?.setFloatUniform("span", width.toFloat(), radius)
    }

    override fun onDraw(canvas: Canvas) {
        if (optics != null && canvas.isHardwareAccelerated) {
            canvas.drawRect(0f, 0f, width.toFloat(), extent, paint)
        }
    }

    private companion object {
        const val EDGE = """
            uniform float2 span;
            uniform float pixel;
            uniform float strength;
            uniform float dark;
            uniform float3 lightColor;

            half4 main(float2 point) {
                float edge = min(point.x, span.x - point.x);
                float radius = span.y;
                float2 delta = radius - float2(edge, point.y);
                float2 arc = max(delta, float2(0.0));
                float reach = length(arc);
                float depth = (radius - reach - min(0.0, max(delta.x, delta.y))) / pixel;
                // Direction of the same circular normal used by the blur clip. Extend the
                // horizontal tangent across the flat top even for subpixel corner radii.
                float normalY = arc.y / max(reach, 0.001);
                float light = smoothstep(0.0, 1.0, normalY);
                light = mix(light, 1.0, smoothstep(0.0, pixel, edge - radius));
                float flatWeight = smoothstep(0.0, 22.0 * pixel, edge);
                light = mix(flatWeight, light, smoothstep(0.0, 3.0 * pixel, radius));
                float side = 1.0 - smoothstep(radius, radius + 12.0 * pixel, point.y);
                float width = mix(0.78, 0.58, light);
                float d = (depth - 0.48) / width;
                float ridge = exp(-0.5 * d * d);
                float glow = 1.0 - smoothstep(0.0, 9.0, depth);
                float shine = strength * light * (ridge + 0.12 * glow);
                float fade = side * smoothstep(-0.4, 0.6, depth);
                // A light panel on a white page needs its own outline: a faint dark line over
                // the outer rim from -0.2 to 0.8, with the white highlight just inside it.
                float clear = 1.0 - dark;
                float separation = clear * 0.06 * side * (1.0 - smoothstep(0.0, 1.0, abs(depth - 0.3) / 0.5));
                float inner = clear * 0.10 * light * smoothstep(0.2, 0.8, depth) *
                    (1.0 - smoothstep(0.8, 4.0 * pixel, depth));
                float white = fade * shine + inner;
                float alpha = separation + white * (1.0 - separation);
                return half4(float4(lightColor * (white * (1.0 - separation)), alpha));
            }
        """
    }
}
