package com.jarvis.assistant.ui.orb

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jarvis.assistant.data.OrbState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

private const val PARTICLE_COUNT = 700
private const val GOLDEN_ANGLE = 2.3999632f // PI * (3 - sqrt(5))

private class SpherePoints(val count: Int) {
    val bx = FloatArray(count)
    val by = FloatArray(count)
    val bz = FloatArray(count)
    val phase = FloatArray(count)

    init {
        val denom = (count - 1).coerceAtLeast(1).toFloat()
        for (i in 0 until count) {
            val y = 1f - (i / denom) * 2f
            val r = sqrt((1f - y * y).coerceAtLeast(0f))
            val theta = GOLDEN_ANGLE * i
            bx[i] = cos(theta) * r
            by[i] = y
            bz[i] = sin(theta) * r
            phase[i] = (i * 0.137f) % (2f * PI.toFloat())
        }
    }
}

@Composable
fun JarvisOrb(
    orbState: OrbState,
    audioLevel: Float,
    modifier: Modifier = Modifier,
    contentDescriptionText: String = "JARVIS 3D neural orb",
    onTap: () -> Unit = {}
) {
    val points = remember { SpherePoints(PARTICLE_COUNT) }
    val smoothedAudio by animateFloatAsState(
        targetValue = audioLevel.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
        label = "orbAudioLevel"
    )

    var rotY by remember { mutableFloatStateOf(0f) }
    var rotX by remember { mutableFloatStateOf(0.24f) }
    var timeSec by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(orbState) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val dt = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    timeSec += dt
                    val speedY = when (orbState) {
                        OrbState.STANDBY -> 0.24f
                        OrbState.LISTENING -> 0.55f + smoothedAudio * 0.9f
                        OrbState.THINKING -> 1.75f
                        OrbState.SPEAKING -> 0.75f + smoothedAudio * 0.8f
                        OrbState.ERROR -> 1.2f
                    }
                    val speedX = when (orbState) {
                        OrbState.STANDBY -> 0.08f
                        OrbState.LISTENING -> 0.20f
                        OrbState.THINKING -> 0.72f
                        OrbState.SPEAKING -> 0.25f
                        OrbState.ERROR -> 0.45f
                    }
                    rotY = (rotY + speedY * dt) % (2f * PI.toFloat())
                    rotX = (rotX + speedX * dt) % (2f * PI.toFloat())
                }
                lastNanos = frameNanos
            }
        }
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val errorColor = MaterialTheme.colorScheme.error

    Box(
        modifier = modifier
            .semantics {
                contentDescription = contentDescriptionText
                role = Role.Button
            }
            .pointerInput(onTap) {
                detectTapGestures(onTap = { onTap() })
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val minDim = min(size.width, size.height)
            if (minDim <= 0f) return@Canvas

            val centerX = size.width * 0.5f
            val centerY = size.height * 0.5f

            val baseRadius = minDim * 0.34f
            val breath = 1f + 0.025f * sin(timeSec * 1.8f)

            val stateExpand = when (orbState) {
                OrbState.STANDBY -> 1f
                OrbState.LISTENING -> 1.03f + smoothedAudio * 0.16f
                OrbState.THINKING -> 0.96f + 0.05f * sin(timeSec * 5.2f)
                OrbState.SPEAKING -> 1.04f + smoothedAudio * 0.20f
                OrbState.ERROR -> 1.02f + 0.04f * sin(timeSec * 18f)
            }

            val sphereRadius = baseRadius * breath * stateExpand

            // Subtle ambient radial halo behind the sphere
            val haloColor = if (orbState == OrbState.ERROR) errorColor else primaryColor
            val haloAlpha = when (orbState) {
                OrbState.STANDBY -> 0.06f
                OrbState.LISTENING -> 0.10f + smoothedAudio * 0.14f
                OrbState.THINKING -> 0.13f
                OrbState.SPEAKING -> 0.12f + smoothedAudio * 0.16f
                OrbState.ERROR -> 0.20f
            }

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        haloColor.copy(alpha = haloAlpha),
                        Color.Transparent
                    ),
                    center = Offset(centerX, centerY),
                    radius = sphereRadius * 1.65f
                ),
                radius = sphereRadius * 1.65f,
                center = Offset(centerX, centerY)
            )

            // Outer orbital telemetry ring
            val ringAlpha = when (orbState) {
                OrbState.STANDBY -> 0.12f
                OrbState.LISTENING -> 0.25f + smoothedAudio * 0.35f
                OrbState.THINKING -> 0.35f
                OrbState.SPEAKING -> 0.28f + smoothedAudio * 0.4f
                OrbState.ERROR -> 0.55f
            }
            drawCircle(
                color = haloColor.copy(alpha = ringAlpha),
                radius = sphereRadius * 1.24f,
                center = Offset(centerX, centerY),
                style = Stroke(width = 1.dp.toPx())
            )

            if (orbState == OrbState.SPEAKING || orbState == OrbState.LISTENING) {
                val pulseRadius = sphereRadius * (1.30f + smoothedAudio * 0.18f)
                drawCircle(
                    color = haloColor.copy(alpha = (0.08f + smoothedAudio * 0.25f).coerceIn(0f, 0.45f)),
                    radius = pulseRadius,
                    center = Offset(centerX, centerY),
                    style = Stroke(width = 0.8.dp.toPx())
                )
            }

            val cosY = cos(rotY)
            val sinY = sin(rotY)
            val cosX = cos(rotX)
            val sinX = sin(rotX)
            val fov = 3.2f

            val baseDotPx = (minDim / 340f).coerceIn(0.8f, 2.2f)

            for (i in 0 until points.count) {
                var px = points.bx[i]
                var py = points.by[i]
                var pz = points.bz[i]

                // Dynamic particle displacement by state
                val pPhase = points.phase[i]
                when (orbState) {
                    OrbState.STANDBY -> {
                        val drift = 1f + 0.015f * sin(timeSec * 1.6f + pPhase)
                        px *= drift
                        py *= drift
                        pz *= drift
                    }
                    OrbState.LISTENING -> {
                        val wave = 1f + (0.04f + smoothedAudio * 0.24f) *
                            sin(py * 6f + timeSec * 7f + pPhase)
                        px *= wave
                        py *= wave
                        pz *= wave
                    }
                    OrbState.THINKING -> {
                        val swirl = 1f + 0.09f * sin(py * 8f - timeSec * 9f + pPhase)
                        px *= swirl
                        py *= swirl
                        pz *= swirl
                    }
                    OrbState.SPEAKING -> {
                        val harmonic = 1f + (0.05f + smoothedAudio * 0.28f) *
                            cos(py * 5f - timeSec * 8.5f + pPhase)
                        px *= harmonic
                        py *= harmonic
                        pz *= harmonic
                    }
                    OrbState.ERROR -> {
                        val jitter = 1f + 0.08f * sin(timeSec * 28f + pPhase * 3f)
                        px *= jitter
                        py *= jitter
                        pz *= jitter
                    }
                }

                // Rotate around Y axis
                val rx = px * cosY - pz * sinY
                val rz1 = px * sinY + pz * cosY

                // Rotate around X axis
                val ry = py * cosX - rz1 * sinX
                val rz = py * sinX + rz1 * cosX

                // 3D perspective projection
                val scale = fov / (fov - rz)
                val sx = centerX + rx * sphereRadius * scale
                val sy = centerY + ry * sphereRadius * scale

                // Depth shading (-1 back .. +1 front)
                val depthNorm = ((rz + 1f) * 0.5f).coerceIn(0f, 1f)
                val alpha = (0.12f + depthNorm * 0.88f).coerceIn(0.08f, 1f)
                val radiusPx = (baseDotPx * (0.75f + depthNorm * 1.15f) * scale)
                    .coerceIn(0.7f, 6.5f)

                val dotColor = if (orbState == OrbState.ERROR && i % 3 == 0) {
                    errorColor.copy(alpha = alpha)
                } else {
                    primaryColor.copy(alpha = alpha)
                }

                drawCircle(
                    color = dotColor,
                    radius = radiusPx,
                    center = Offset(sx, sy)
                )
            }
        }
    }
}
