package com.example.voice

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.Choreographer
import android.view.View
import com.example.domain.model.MiniOrbVisualState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure, testable visual specification for the Glass Core Orb.
 * Translates genuine assistant state and microphone/audio RMS strictly into restrained,
 * physically plausible glass optics — never fake activity, neon glare, or cartoon motion.
 */
data class GlassOrbFrameTarget(
    val coreColor: Int,
    val coreIntensity: Float,
    val coreRadiusFactor: Float,
    val rimIntensity: Float,
    val sphereScale: Float,
    val orbitalMotionFactor: Float,
    val desaturation: Float,
    val showMuteIndicator: Boolean,
    val showExecutionArc: Boolean,
    val continuouslyAnimating: Boolean
)

object GlassOrbVisualSpec {
    const val SPHERE_DIAMETER_DP = 54f
    const val CONTAINER_SIZE_DP = 68f // 54dp sphere + 7dp shadow margin per side (>= 48dp touch target)

    // Restrained midnight-blue exterior & ice-blue illuminated core palette
    const val CORE_IDLE: Int = 0xFF7AC6F5.toInt()       // #7AC6F5 soft ice blue
    const val CORE_LISTENING: Int = 0xFF90D6FF.toInt()  // #90D6FF crisp ice blue
    const val CORE_THINKING: Int = 0xFF8CB8EC.toInt()   // #8CB8EC glacier blue
    const val CORE_SPEAKING: Int = 0xFF8AD4FA.toInt()   // #8AD4FA clear ice blue
    const val CORE_EXECUTING: Int = 0xFF74C8F0.toInt()  // #74C8F0 optical cyan-blue
    const val CORE_SUCCESS: Int = 0xFF69BFA8.toInt()    // #69BFA8 muted sea-glass teal
    const val CORE_ERROR: Int = 0xFFCFA065.toInt()      // #CFA065 muted warm amber
    const val CORE_MUTED: Int = 0xFF6F7E91.toInt()      // #6F7E91 desaturated slate gray

    fun resolveTarget(
        state: MiniOrbVisualState,
        rawRms: Float,
        breathPhaseRad: Double,
        reducedMotion: Boolean
    ): GlassOrbFrameTarget {
        val rms = rawRms.coerceIn(0f, 1f)
        val breathWave = if (reducedMotion) 0f else sin(breathPhaseRad).toFloat()

        return when (state) {
            MiniOrbVisualState.STANDBY -> GlassOrbFrameTarget(
                coreColor = CORE_IDLE,
                coreIntensity = 0.44f + breathWave * 0.06f,
                coreRadiusFactor = 0.46f + breathWave * 0.02f,
                rimIntensity = 0.46f + breathWave * 0.04f,
                sphereScale = if (reducedMotion) 1.0f else 1.0f + breathWave * 0.011f,
                orbitalMotionFactor = 0f,
                desaturation = 0f,
                showMuteIndicator = false,
                showExecutionArc = false,
                continuouslyAnimating = !reducedMotion
            )

            MiniOrbVisualState.WAKE_DETECTED -> GlassOrbFrameTarget(
                coreColor = CORE_LISTENING,
                coreIntensity = 0.72f + rms * 0.16f,
                coreRadiusFactor = 0.54f + rms * 0.05f,
                rimIntensity = 0.72f,
                sphereScale = if (reducedMotion) 1.0f else 1.028f,
                orbitalMotionFactor = 0f,
                desaturation = 0f,
                showMuteIndicator = false,
                showExecutionArc = false,
                continuouslyAnimating = !reducedMotion
            )

            MiniOrbVisualState.LISTENING -> GlassOrbFrameTarget(
                coreColor = CORE_LISTENING,
                // Strictly microphone-reactive illumination (calm base when silent)
                coreIntensity = 0.54f + rms * 0.34f,
                coreRadiusFactor = 0.48f + rms * 0.12f,
                rimIntensity = 0.54f + rms * 0.28f,
                sphereScale = if (reducedMotion) 1.0f else 1.0f + rms * 0.032f,
                orbitalMotionFactor = 0f,
                desaturation = 0f,
                showMuteIndicator = false,
                showExecutionArc = false,
                continuouslyAnimating = false
            )

            MiniOrbVisualState.UNDERSTANDING -> GlassOrbFrameTarget(
                coreColor = CORE_THINKING,
                coreIntensity = 0.60f + breathWave * 0.05f,
                coreRadiusFactor = 0.50f,
                rimIntensity = 0.58f + breathWave * 0.04f,
                sphereScale = 1.0f,
                orbitalMotionFactor = if (reducedMotion) 0f else 1.0f,
                desaturation = 0f,
                showMuteIndicator = false,
                showExecutionArc = false,
                continuouslyAnimating = !reducedMotion
            )

            MiniOrbVisualState.EXECUTING -> GlassOrbFrameTarget(
                coreColor = CORE_EXECUTING,
                coreIntensity = 0.62f + breathWave * 0.05f,
                coreRadiusFactor = 0.50f,
                rimIntensity = 0.62f,
                sphereScale = 1.0f,
                orbitalMotionFactor = if (reducedMotion) 0f else 0.75f,
                desaturation = 0f,
                showMuteIndicator = false,
                showExecutionArc = true,
                continuouslyAnimating = !reducedMotion
            )

            MiniOrbVisualState.SPEAKING -> GlassOrbFrameTarget(
                coreColor = CORE_SPEAKING,
                // Gentle audio-reactive pulsing strictly driven by real output level
                coreIntensity = 0.52f + rms * 0.32f,
                coreRadiusFactor = 0.47f + rms * 0.14f,
                rimIntensity = 0.52f + rms * 0.26f,
                sphereScale = if (reducedMotion) 1.0f else 1.0f + rms * 0.038f,
                orbitalMotionFactor = 0f,
                desaturation = 0f,
                showMuteIndicator = false,
                showExecutionArc = false,
                continuouslyAnimating = false
            )

            MiniOrbVisualState.SUCCESS -> GlassOrbFrameTarget(
                coreColor = CORE_SUCCESS,
                coreIntensity = 0.64f,
                coreRadiusFactor = 0.52f,
                rimIntensity = 0.66f,
                sphereScale = 1.0f,
                orbitalMotionFactor = 0f,
                desaturation = 0f,
                showMuteIndicator = false,
                showExecutionArc = false,
                continuouslyAnimating = false
            )

            MiniOrbVisualState.ERROR -> GlassOrbFrameTarget(
                coreColor = CORE_ERROR,
                coreIntensity = 0.62f,
                coreRadiusFactor = 0.50f,
                rimIntensity = 0.64f,
                sphereScale = 1.0f,
                orbitalMotionFactor = 0f,
                desaturation = 0f,
                showMuteIndicator = false,
                showExecutionArc = false,
                continuouslyAnimating = false
            )

            MiniOrbVisualState.MUTED -> GlassOrbFrameTarget(
                coreColor = CORE_MUTED,
                coreIntensity = 0.20f,
                coreRadiusFactor = 0.38f,
                rimIntensity = 0.28f,
                sphereScale = 0.985f,
                orbitalMotionFactor = 0f,
                desaturation = 1.0f,
                showMuteIndicator = true,
                showExecutionArc = false,
                continuouslyAnimating = false
            )
        }
    }

    fun blendArgb(from: Int, to: Int, fraction: Float): Int {
        val f = fraction.coerceIn(0f, 1f)
        val aFrom = (from ushr 24) and 0xFF
        val rFrom = (from ushr 16) and 0xFF
        val gFrom = (from ushr 8) and 0xFF
        val bFrom = from and 0xFF
        val a = (aFrom + (((to ushr 24) and 0xFF) - aFrom) * f).toInt()
        val r = (rFrom + (((to ushr 16) and 0xFF) - rFrom) * f).toInt()
        val g = (gFrom + (((to ushr 8) and 0xFF) - gFrom) * f).toInt()
        val b = (bFrom + ((to and 0xFF) - bFrom) * f).toInt()
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun isSystemReducedMotion(context: Context): Boolean {
        val animatorsOff = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            !ValueAnimator.areAnimatorsEnabled()
        } else {
            false
        }
        val scale = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        return animatorsOff || scale <= 0f
    }
}

/**
 * Premium translucent midnight-blue Glass Core Orb floating companion view.
 *
 * Rendering & battery notes:
 * - Zero object allocations inside onDraw(): all Paints, Paths, RectFs, Matrices, and Shaders are cached.
 * - Dynamically adapts shadows and edge highlights to Dark and Light themes.
 * - Honors reduced-motion accessibility settings and pauses its Choreographer loop when settled/muted/hidden.
 */
class GlassCoreOrbView(context: Context) : View(context), Choreographer.FrameCallback {

    private var state: MiniOrbVisualState = MiniOrbVisualState.STANDBY
    private var targetRms: Float = 0f
    private var taskFraction: Float = 0f
    private var isDarkTheme: Boolean = detectDarkTheme(context.resources.configuration)
    private var reducedMotion: Boolean = GlassOrbVisualSpec.isSystemReducedMotion(context)

    // Smoothly interpolated optical state
    private var smoothRms: Float = 0f
    private var smoothIntensity: Float = 0.44f
    private var smoothCoreRadius: Float = 0.46f
    private var smoothRimIntensity: Float = 0.46f
    private var smoothScale: Float = 1.0f
    private var smoothDesat: Float = 0f
    private var smoothCoreColor: Int = GlassOrbVisualSpec.CORE_IDLE
    private var smoothOrbitFactor: Float = 0f
    private var smoothMuteAlpha: Float = 0f
    private var smoothArcAlpha: Float = 0f
    private var smoothTaskFraction: Float = 0f

    // Slow optical cycles (idle breathing ~5.4s, internal thinking drift ~4.6s)
    private var breathPhaseRad: Double = 0.0
    private var orbitPhaseRad: Double = 0.0

    // Frame scheduling state
    private var running: Boolean = false
    private var frameScheduled: Boolean = false
    private var lastFrameNanos: Long = 0L

    // Cached geometry
    private var cachedWidth: Float = 0f
    private var cachedHeight: Float = 0f
    private var sphereRadiusPx: Float = 0f
    private var centerX: Float = 0f
    private var centerY: Float = 0f

    private val sphereClipPath = Path()
    private val micBodyRect = RectF()
    private val micArcRect = RectF()
    private val progressArcRect = RectF()
    private val causticPath = Path()
    private val specularPath = Path()
    private val coreMatrix = Matrix()
    private val sweepMatrix = Matrix()

    // Cached Paints (zero per-frame allocation)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val depthShadePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val causticPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val specularPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val microGlintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val innerBevelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val contrastRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    // Cached shaders
    private var coreShader: RadialGradient? = null
    private var mutedBodyShader: RadialGradient? = null
    private var activeBodyShader: RadialGradient? = null
    private var sweepShader: SweepGradient? = null
    private var lastTintedCoreColor: Int = Int.MIN_VALUE

    private val densityPx: Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, 1f, resources.displayMetrics
    )

    init {
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        updateAccessibilityLabel()
    }

    fun startAnim() {
        reducedMotion = GlassOrbVisualSpec.isSystemReducedMotion(context)
        running = true
        if (windowVisibility == VISIBLE && isAttachedToWindow) {
            scheduleNextFrame()
        }
    }

    fun stopAnim() {
        running = false
        unscheduleFrame()
    }

    fun updateCompanionVisuals(
        visualState: MiniOrbVisualState,
        rmsLevel: Float,
        taskFraction: Float
    ) {
        val stateChanged = visualState != this.state
        val rmsChanged = abs(rmsLevel - this.targetRms) > 0.008f
        val fractionChanged = abs(taskFraction - this.taskFraction) > 0.008f

        this.state = visualState
        this.targetRms = rmsLevel.coerceIn(0f, 1f)
        this.taskFraction = taskFraction.coerceIn(0f, 1f)

        if (stateChanged) {
            updateAccessibilityLabel()
        }
        if (stateChanged || rmsChanged || fractionChanged) {
            if (running && windowVisibility == VISIBLE && isAttachedToWindow) {
                scheduleNextFrame()
            } else {
                invalidate()
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        reducedMotion = GlassOrbVisualSpec.isSystemReducedMotion(context)
        isDarkTheme = detectDarkTheme(resources.configuration)
        rebuildStaticShaders()
        if (running && windowVisibility == VISIBLE) {
            scheduleNextFrame()
        }
    }

    override fun onDetachedFromWindow() {
        unscheduleFrame()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) {
            reducedMotion = GlassOrbVisualSpec.isSystemReducedMotion(context)
            if (running) scheduleNextFrame()
        } else {
            unscheduleFrame()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val darkNow = detectDarkTheme(newConfig)
        if (darkNow != isDarkTheme) {
            isDarkTheme = darkNow
            rebuildStaticShaders()
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cachedWidth = w.toFloat()
        cachedHeight = h.toFloat()
        centerX = cachedWidth * 0.5f
        centerY = cachedHeight * 0.5f
        // Lock the glass sphere to ~54dp inside the 68dp touch target, clamped safely to bounds
        val desiredRadius = (GlassOrbVisualSpec.SPHERE_DIAMETER_DP * 0.5f) * densityPx
        val maxFitRadius = (minOf(cachedWidth, cachedHeight) * 0.5f) - (5.5f * densityPx)
        sphereRadiusPx = minOf(desiredRadius, maxFitRadius).coerceAtLeast(12f)
        rebuildStaticShaders()
    }

    private fun scheduleNextFrame() {
        if (!frameScheduled && running && isAttachedToWindow && windowVisibility == VISIBLE) {
            frameScheduled = true
            lastFrameNanos = 0L
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun unscheduleFrame() {
        if (frameScheduled) {
            frameScheduled = false
            lastFrameNanos = 0L
            Choreographer.getInstance().removeFrameCallback(this)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        frameScheduled = false
        if (!running || !isAttachedToWindow || windowVisibility != VISIBLE) return

        val dtSec = if (lastFrameNanos == 0L) {
            0.016f
        } else {
            ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.004f, 0.05f)
        }
        lastFrameNanos = frameTimeNanos

        if (!reducedMotion) {
            // Barely noticeable idle breathing (~5.4s period) and slow internal light drift (~4.6s period)
            breathPhaseRad = (breathPhaseRad + dtSec * (2.0 * PI / 5.4)) % (2.0 * PI)
            orbitPhaseRad = (orbitPhaseRad + dtSec * (2.0 * PI / 4.6)) % (2.0 * PI)
        }

        // Smooth exponential audio & state interpolation (no snapping, natural optical settle)
        val rmsSpeed = if (targetRms > smoothRms) 18f else 7.5f
        smoothRms += (targetRms - smoothRms) * (1f - kotlin.math.exp(-rmsSpeed * dtSec))
        if (abs(smoothRms - targetRms) < 0.002f) smoothRms = targetRms

        val target = GlassOrbVisualSpec.resolveTarget(
            state = state,
            rawRms = smoothRms,
            breathPhaseRad = breathPhaseRad,
            reducedMotion = reducedMotion
        )

        val stateEase = if (reducedMotion) 1f else (1f - kotlin.math.exp(-7.5f * dtSec))
        smoothIntensity += (target.coreIntensity - smoothIntensity) * stateEase
        smoothCoreRadius += (target.coreRadiusFactor - smoothCoreRadius) * stateEase
        smoothRimIntensity += (target.rimIntensity - smoothRimIntensity) * stateEase
        smoothScale += (target.sphereScale - smoothScale) * stateEase
        smoothDesat += (target.desaturation - smoothDesat) * stateEase
        smoothOrbitFactor += (target.orbitalMotionFactor - smoothOrbitFactor) * stateEase
        smoothMuteAlpha += ((if (target.showMuteIndicator) 1f else 0f) - smoothMuteAlpha) * stateEase
        smoothArcAlpha += ((if (target.showExecutionArc) 1f else 0f) - smoothArcAlpha) * stateEase
        smoothTaskFraction += (taskFraction - smoothTaskFraction) * (1f - kotlin.math.exp(-6.0f * dtSec))
        smoothCoreColor = GlassOrbVisualSpec.blendArgb(smoothCoreColor, target.coreColor, stateEase)

        invalidate()

        val settled = abs(smoothRms - targetRms) < 0.003f &&
            abs(smoothIntensity - target.coreIntensity) < 0.004f &&
            abs(smoothCoreRadius - target.coreRadiusFactor) < 0.004f &&
            abs(smoothRimIntensity - target.rimIntensity) < 0.004f &&
            abs(smoothScale - target.sphereScale) < 0.002f &&
            abs(smoothDesat - target.desaturation) < 0.004f &&
            abs(smoothOrbitFactor - target.orbitalMotionFactor) < 0.004f &&
            abs(smoothMuteAlpha - (if (target.showMuteIndicator) 1f else 0f)) < 0.005f &&
            abs(smoothArcAlpha - (if (target.showExecutionArc) 1f else 0f)) < 0.005f &&
            abs(smoothTaskFraction - taskFraction) < 0.005f

        // Sleep the Choreographer completely when muted or reduced-motion has settled (0% battery drain)
        if (target.continuouslyAnimating || !settled) {
            scheduleNextFrame()
        }
    }

    private fun rebuildStaticShaders() {
        val r = sphereRadiusPx
        if (r <= 4f) return
        val cx = centerX
        val cy = centerY

        // 1. Soft ambient drop shadow anchored slightly below the glass sphere
        val shadowOffsetY = r * 0.11f
        val shadowR = r * 1.24f
        val shadowCoreAlpha = if (isDarkTheme) 152 else 98
        val shadowMidAlpha = if (isDarkTheme) 64 else 38
        shadowPaint.shader = RadialGradient(
            cx, cy + shadowOffsetY, shadowR,
            intArrayOf(
                Color.argb(shadowCoreAlpha, 2, 7, 18),
                Color.argb(shadowMidAlpha, 4, 12, 28),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.56f, 0.80f, 1.0f),
            Shader.TileMode.CLAMP
        )

        // 2. Deep midnight-blue translucent smoked glass shell (active + desaturated muted)
        val glassAlphaOuter = if (isDarkTheme) 222 else 238
        val glassAlphaMid = if (isDarkTheme) 210 else 228
        val glassAlphaInner = if (isDarkTheme) 196 else 218
        activeBodyShader = RadialGradient(
            cx - r * 0.24f, cy - r * 0.26f, r * 1.38f,
            intArrayOf(
                Color.argb(glassAlphaInner, 26, 56, 102),  // cool translucent midnight entry
                Color.argb(glassAlphaMid, 12, 29, 60),     // rich midnight blue
                Color.argb(glassAlphaOuter, 6, 14, 32),    // deep sapphire rim depth
                Color.argb(if (isDarkTheme) 235 else 246, 3, 9, 22)
            ),
            floatArrayOf(0.0f, 0.42f, 0.78f, 1.0f),
            Shader.TileMode.CLAMP
        )
        mutedBodyShader = RadialGradient(
            cx - r * 0.22f, cy - r * 0.24f, r * 1.34f,
            intArrayOf(
                Color.argb(if (isDarkTheme) 205 else 228, 48, 57, 72),
                Color.argb(if (isDarkTheme) 215 else 235, 29, 36, 48),
                Color.argb(if (isDarkTheme) 228 else 242, 16, 21, 30)
            ),
            floatArrayOf(0.0f, 0.56f, 1.0f),
            Shader.TileMode.CLAMP
        )

        // 3. Lower-half concave optical darkening for convincing thick glass refraction
        depthShadePaint.shader = LinearGradient(
            cx, cy - r, cx, cy + r,
            intArrayOf(
                Color.argb(26, 195, 226, 255),
                Color.TRANSPARENT,
                Color.argb(92, 2, 7, 19)
            ),
            floatArrayOf(0.0f, 0.46f, 1.0f),
            Shader.TileMode.CLAMP
        )

        // 4. Delicate upper-left primary glass reflection crescent
        specularPath.reset()
        val specOuter = RectF(cx - r * 0.80f, cy - r * 0.82f, cx + r * 0.72f, cy + r * 0.62f)
        val specInner = RectF(cx - r * 0.76f, cy - r * 0.68f, cx + r * 0.78f, cy + r * 0.76f)
        specularPath.addArc(specOuter, 206f, 70f)
        specularPath.arcTo(specInner, 276f, -70f, false)
        specularPath.close()

        specularPaint.shader = LinearGradient(
            cx - r * 0.55f, cy - r * 0.80f,
            cx + r * 0.10f, cy - r * 0.18f,
            intArrayOf(
                Color.argb(if (isDarkTheme) 128 else 156, 232, 244, 255),
                Color.argb(if (isDarkTheme) 42 else 56, 196, 226, 255),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.0f, 0.52f, 1.0f),
            Shader.TileMode.CLAMP
        )

        // 5. Opposite bottom-right refracted caustic arc inside the glass sphere
        causticPath.reset()
        val caustRect = RectF(cx - r * 0.84f, cy - r * 0.84f, cx + r * 0.84f, cy + r * 0.84f)
        causticPath.addArc(caustRect, 22f, 76f)
        causticPaint.style = Paint.Style.STROKE
        causticPaint.strokeCap = Paint.Cap.ROUND
        causticPaint.strokeWidth = r * 0.085f
        causticPaint.shader = LinearGradient(
            cx + r * 0.10f, cy + r * 0.82f,
            cx + r * 0.78f, cy + r * 0.15f,
            intArrayOf(
                Color.TRANSPARENT,
                Color.argb(68, 138, 206, 248),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.0f, 0.52f, 1.0f),
            Shader.TileMode.CLAMP
        )

        // 6. Outer Fresnel glass edge highlight
        rimPaint.strokeWidth = 1.15f * densityPx
        rimPaint.shader = LinearGradient(
            cx - r, cy - r, cx + r, cy + r,
            intArrayOf(
                Color.argb(215, 210, 236, 255),
                Color.argb(95, 118, 178, 232),
                Color.argb(38, 20, 48, 92),
                Color.argb(122, 148, 206, 248)
            ),
            floatArrayOf(0.0f, 0.36f, 0.72f, 1.0f),
            Shader.TileMode.CLAMP
        )

        // 7. Whisper-thin inner glass bevel ring
        innerBevelPaint.strokeWidth = 0.75f * densityPx
        innerBevelPaint.color = Color.argb(if (isDarkTheme) 36 else 48, 186, 222, 255)

        // 8. Crisp outer hairline contrast ring so the sphere pops cleanly on light backgrounds too
        contrastRingPaint.strokeWidth = 0.85f * densityPx
        contrastRingPaint.color = if (isDarkTheme) {
            Color.argb(72, 128, 184, 235)
        } else {
            Color.argb(64, 11, 26, 51)
        }

        // 9. Unit internal optical core gradient (repositioned & scaled via Matrix in onDraw)
        lastTintedCoreColor = Int.MIN_VALUE
        rebuildCoreShader(smoothCoreColor)

        // 10. Subtle internal thinking sweep (ultra-restrained glacial glint)
        sweepShader = SweepGradient(
            0f, 0f,
            intArrayOf(
                Color.TRANSPARENT,
                Color.argb(74, 168, 218, 255),
                Color.TRANSPARENT,
                Color.TRANSPARENT
            ),
            floatArrayOf(0.0f, 0.14f, 0.32f, 1.0f)
        )
        sweepPaint.shader = sweepShader

        // 11. Subtle circular clip path (reused every frame)
        sphereClipPath.reset()
        sphereClipPath.addCircle(cx, cy, r, Path.Direction.CW)

        // 12. Execution progress ring rect
        val arcPad = 2.6f * densityPx
        progressArcRect.set(cx - r - arcPad, cy - r - arcPad, cx + r + arcPad, cy + r + arcPad)
        progressPaint.strokeWidth = 1.6f * densityPx

        // 13. Crisp minimal muted-microphone icon geometry centered inside sphere
        val u = r * 0.115f
        micBodyRect.set(cx - u * 1.35f, cy - u * 2.55f, cx + u * 1.35f, cy + u * 0.55f)
        micArcRect.set(cx - u * 2.35f, cy - u * 1.25f, cx + u * 2.35f, cy + u * 1.75f)
        iconPaint.strokeWidth = (1.55f * densityPx).coerceAtLeast(2.2f)
    }

    private fun rebuildCoreShader(color: Int) {
        val r = color.let { Color.red(it) }
        val g = color.let { Color.green(it) }
        val b = color.let { Color.blue(it) }
        coreShader = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(
                Color.argb(230, minOf(255, r + 48), minOf(255, g + 34), minOf(255, b + 16)),
                Color.argb(138, r, g, b),
                Color.argb(38, r, g, b),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.0f, 0.34f, 0.68f, 1.0f),
            Shader.TileMode.CLAMP
        )
        corePaint.shader = coreShader
        lastTintedCoreColor = color
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val r = sphereRadiusPx
        if (r <= 4f) return
        val cx = centerX
        val cy = centerY

        // 1. Soft ambient contact shadow (outside sphere scale so it stays grounded)
        canvas.drawCircle(cx, cy + r * 0.11f, r * 1.24f, shadowPaint)

        // Slight restrained optical scale breathing (never exaggerated)
        val saveScale = canvas.save()
        canvas.scale(smoothScale, smoothScale, cx, cy)

        // 2. Clipped glass sphere interior
        val saveClip = canvas.save()
        canvas.clipPath(sphereClipPath)

        // Base midnight-blue translucent glass shell + desaturated blend when muted
        glassBodyPaint.shader = activeBodyShader
        glassBodyPaint.alpha = 255
        canvas.drawCircle(cx, cy, r, glassBodyPaint)
        if (smoothDesat > 0.01f) {
            glassBodyPaint.shader = mutedBodyShader
            glassBodyPaint.alpha = (smoothDesat * 255f).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r, glassBodyPaint)
        }

        // Optical ice-blue illuminated core (slowly drifts internally during Thinking/Executing)
        if (lastTintedCoreColor != smoothCoreColor) {
            rebuildCoreShader(smoothCoreColor)
        }
        val driftRadius = r * 0.24f * smoothOrbitFactor
        val coreCx = cx + (cos(orbitPhaseRad) * driftRadius).toFloat()
        val coreCy = cy + r * 0.07f + (sin(orbitPhaseRad) * driftRadius * 0.65).toFloat()
        val coreRadius = r * (smoothCoreRadius * 1.48f)

        coreMatrix.reset()
        coreMatrix.setScale(coreRadius, coreRadius)
        coreMatrix.postTranslate(coreCx, coreCy)
        coreShader?.setLocalMatrix(coreMatrix)
        corePaint.alpha = (smoothIntensity * 255f).toInt().coerceIn(0, 255)
        canvas.drawCircle(coreCx, coreCy, coreRadius, corePaint)

        // Ultra-subtle internal light sweep while Thinking/Executing
        if (smoothOrbitFactor > 0.02f) {
            val angleDeg = (orbitPhaseRad * 180.0 / PI).toFloat()
            sweepMatrix.reset()
            sweepMatrix.setRotate(angleDeg)
            sweepMatrix.postTranslate(cx, cy)
            sweepShader?.setLocalMatrix(sweepMatrix)
            sweepPaint.alpha = (smoothOrbitFactor * 165f).toInt().coerceIn(0, 180)
            canvas.drawCircle(cx, cy, r, sweepPaint)
        }

        // Lower-sphere refractive depth gradient
        canvas.drawCircle(cx, cy, r, depthShadePaint)

        // Bottom-right subsurface caustic refraction band
        causticPaint.alpha = (smoothRimIntensity * (1f - smoothDesat * 0.65f) * 235f).toInt().coerceIn(28, 225)
        canvas.drawPath(causticPath, causticPaint)

        // Restrained primary upper-left glass reflection crescent
        specularPaint.alpha = (205 - smoothDesat * 65f).toInt().coerceIn(110, 225)
        canvas.drawPath(specularPath, specularPaint)

        // Whisper-soft lower-right opposite secondary glint
        microGlintPaint.color = Color.argb(
            ((86 - smoothDesat * 38f) * (0.7f + smoothRimIntensity * 0.3f)).toInt().coerceIn(26, 110),
            210, 236, 255
        )
        canvas.drawCircle(cx + r * 0.44f, cy + r * 0.48f, r * 0.055f, microGlintPaint)

        // Minimal inner bevel hairline for precision glass edge thickness
        canvas.drawCircle(cx, cy, r - 1.5f * densityPx, innerBevelPaint)

        // Clear, minimalist mute indicator glyph when muted
        if (smoothMuteAlpha > 0.02f) {
            drawMuteGlyph(canvas, cx, cy, r, smoothMuteAlpha)
        }

        canvas.restoreToCount(saveClip)

        // 3. Delicate outer Fresnel rim & theme-aware hairline contrast edge
        canvas.drawCircle(cx, cy, r - 0.5f * densityPx, contrastRingPaint)
        rimPaint.alpha = (110 + smoothRimIntensity * 140f).toInt().coerceIn(95, 250)
        canvas.drawCircle(cx, cy, r - 0.6f * densityPx, rimPaint)

        // 4. Restrained outer optical progress arc only while actively executing a task
        if (smoothArcAlpha > 0.02f) {
            progressPaint.color = Color.argb(
                (smoothArcAlpha * 215f).toInt().coerceIn(0, 220),
                Color.red(smoothCoreColor),
                Color.green(smoothCoreColor),
                Color.blue(smoothCoreColor)
            )
            val startDeg = if (reducedMotion) -90f else -90f + (orbitPhaseRad * 180.0 / PI).toFloat() * 0.65f
            val sweepDeg = (smoothTaskFraction.coerceIn(0.16f, 1f) * 320f)
            canvas.drawArc(progressArcRect, startDeg, sweepDeg, false, progressPaint)
        }

        canvas.restoreToCount(saveScale)
    }

    private fun drawMuteGlyph(canvas: Canvas, cx: Float, cy: Float, r: Float, alphaFrac: Float) {
        val u = r * 0.115f
        val strokeAlpha = (alphaFrac * 228f).toInt().coerceIn(0, 232)

        // Subtle smoked backdrop disc behind the glyph for legibility on any screen
        iconFillPaint.color = Color.argb((alphaFrac * 125f).toInt(), 8, 14, 24)
        canvas.drawCircle(cx, cy, r * 0.44f, iconFillPaint)

        iconPaint.color = Color.argb(strokeAlpha, 218, 226, 236)
        // Minimal microphone capsule
        canvas.drawRoundRect(micBodyRect, u * 1.35f, u * 1.35f, iconPaint)
        // Cradle U-arc
        canvas.drawArc(micArcRect, 0f, 180f, false, iconPaint)
        // Stand stem + base
        canvas.drawLine(cx, cy + u * 1.75f, cx, cy + u * 2.85f, iconPaint)
        canvas.drawLine(cx - u * 1.3f, cy + u * 2.85f, cx + u * 1.3f, cy + u * 2.85f, iconPaint)

        // Clean diagonal slash (muted slate-white with tiny dark under-stroke for separation)
        val sx1 = cx - u * 2.45f
        val sy1 = cy + u * 2.35f
        val sx2 = cx + u * 2.45f
        val sy2 = cy - u * 2.45f
        val prevWidth = iconPaint.strokeWidth
        iconPaint.strokeWidth = prevWidth + 1.8f * densityPx
        iconPaint.color = Color.argb((alphaFrac * 190f).toInt(), 12, 18, 28)
        canvas.drawLine(sx1, sy1, sx2, sy2, iconPaint)

        iconPaint.strokeWidth = prevWidth
        iconPaint.color = Color.argb(strokeAlpha, 226, 232, 240)
        canvas.drawLine(sx1, sy1, sx2, sy2, iconPaint)
    }

    private fun updateAccessibilityLabel() {
        contentDescription = when (state) {
            MiniOrbVisualState.STANDBY -> "ZYRAX Assistant — Idle"
            MiniOrbVisualState.WAKE_DETECTED -> "ZYRAX Assistant — Awake"
            MiniOrbVisualState.LISTENING -> "ZYRAX Assistant — Listening"
            MiniOrbVisualState.UNDERSTANDING -> "ZYRAX Assistant — Thinking"
            MiniOrbVisualState.EXECUTING -> "ZYRAX Assistant — Executing"
            MiniOrbVisualState.SPEAKING -> "ZYRAX Assistant — Speaking"
            MiniOrbVisualState.SUCCESS -> "ZYRAX Assistant — Done"
            MiniOrbVisualState.ERROR -> "ZYRAX Assistant — Alert"
            MiniOrbVisualState.MUTED -> "ZYRAX Assistant — Muted"
        }
    }

    private fun detectDarkTheme(config: Configuration): Boolean {
        val mode = config.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mode != Configuration.UI_MODE_NIGHT_NO
    }
}
