/*
 * Copyright (c) 2026 DuckDuckGo
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.duckduckgo.app.fire.ember

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RuntimeShader
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import com.airbnb.lottie.LottieAnimationView

/**
 * The Ember burn: a line of flame that climbs the screen and leaves charcoal with dying embers behind it, in
 * the colours of the app's logo. It is drawn by a shader, so it needs Android 13.
 *
 * It is laid over the view that plays the other burn animations and takes its timing from that view, so
 * everything that waits for, speeds up or cancels the animation keeps working unchanged.
 */
object EmberBurn {
    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /**
     * Shows the Ember burn on [view] in place of the animation it has loaded. Does nothing where the shader is
     * not supported, which leaves the loaded animation showing.
     */
    fun attachTo(view: LottieAnimationView) {
        if (!isSupported()) return
        // A device whose graphics driver rejects the shader keeps the loaded animation.
        val burn = runCatching { EmberBurnDrawable() }.getOrNull() ?: return
        view.imageAlpha = 0
        view.foreground = burn
        view.addAnimatorUpdateListener { burn.progress = view.progress }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class EmberBurnDrawable : Drawable() {
    private val shader = RuntimeShader(SHADER)
    private val paint = Paint().apply { this.shader = this@EmberBurnDrawable.shader }
    private val startedAt = SystemClock.uptimeMillis()

    var progress: Float = 0f
        set(value) {
            field = value
            invalidateSelf()
        }

    override fun draw(canvas: Canvas) {
        val area = bounds
        if (area.isEmpty) return
        shader.setFloatUniform("iResolution", area.width().toFloat(), area.height().toFloat())
        shader.setFloatUniform("iTime", (SystemClock.uptimeMillis() - startedAt) / 1000f)
        shader.setFloatUniform("iProgress", progress)
        canvas.drawRect(area, paint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    private companion object {
        // Colours are the logo's: charcoal #1D2126, orange #F0791E, amber #FFB833.
        const val SHADER = """
            uniform float2 iResolution;
            uniform float iTime;
            uniform float iProgress;

            const float3 CHARCOAL = float3(0.114, 0.129, 0.149);
            const float3 ORANGE = float3(0.941, 0.475, 0.118);
            const float3 AMBER = float3(1.0, 0.722, 0.2);

            float hash(float2 p) {
                p = fract(p * float2(123.34, 456.21));
                p += dot(p, p + 45.32);
                return fract(p.x * p.y);
            }

            float noise(float2 p) {
                float2 i = floor(p);
                float2 f = fract(p);
                f = f * f * (3.0 - 2.0 * f);
                float a = hash(i);
                float b = hash(i + float2(1.0, 0.0));
                float c = hash(i + float2(0.0, 1.0));
                float d = hash(i + float2(1.0, 1.0));
                return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
            }

            float fbm(float2 p) {
                float v = 0.0;
                float a = 0.5;
                for (int i = 0; i < 5; i++) {
                    v += a * noise(p);
                    p *= 2.0;
                    a *= 0.5;
                }
                return v;
            }

            half4 main(float2 fragCoord) {
                float2 uv = fragCoord / iResolution;
                uv.y = 1.0 - uv.y;
                float2 p = float2(uv.x * iResolution.x / iResolution.y, uv.y);

                // The burn line passes the top of the screen at three quarters of the way through.
                float burnLine = iProgress / 0.75 * 1.45 - 0.2;
                float ragged = fbm(p * float2(5.0, 3.0) + float2(0.0, -iTime * 1.4));
                float d = uv.y - burnLine + (ragged - 0.5) * 0.4;

                // Above the line: tongues of flame, amber at the root and orange at the tips.
                float lick = fbm(p * float2(11.0, 3.5) + float2(0.0, -iTime * 3.2));
                float reach = 0.025 + lick * lick * 0.42;
                float flame = (1.0 - smoothstep(reach * 0.55, reach, d)) * step(0.0, d);
                float3 flameColour = mix(AMBER, ORANGE, smoothstep(0.15, 0.9, d / reach));

                // Below the line: charcoal that glows where it has only just burnt.
                float burnt = step(d, 0.0);
                float age = -d;
                float glow = pow(fbm(p * 7.0 + float2(iTime * 0.15, -iTime * 0.25)), 2.5) * 3.0;
                glow *= 1.0 - smoothstep(0.0, 0.55, age);
                float rim = 1.0 - smoothstep(0.0, 0.035, age);
                float3 body = min(CHARCOAL + ORANGE * glow + AMBER * rim, float3(1.0, 0.8, 0.35));

                // Sparks thrown up ahead of the line: small round dots that drift as they rise.
                float2 grid = float2(p.x * 26.0 + sin(iTime * 2.0 + p.y * 9.0) * 0.3, p.y * 26.0 - iTime * 5.0);
                float2 cell = floor(grid);
                float2 offset = float2(hash(cell + 3.1), hash(cell + 7.7)) * 0.6 + 0.2;
                float dot = 1.0 - smoothstep(0.04, 0.11, length(fract(grid) - offset));
                float spark = dot * step(0.9, hash(cell)) * (1.0 - smoothstep(0.02, 0.38, d)) * step(0.0, d);

                float3 colour = mix(flameColour, body, burnt);
                float alpha = max(burnt, flame);
                colour = mix(colour, AMBER, spark);
                alpha = max(alpha, spark);

                // Everything cools and clears at the end, so what is underneath comes back.
                alpha *= 1.0 - smoothstep(0.82, 1.0, iProgress);
                return half4(colour * alpha, alpha);
            }
        """
    }
}
