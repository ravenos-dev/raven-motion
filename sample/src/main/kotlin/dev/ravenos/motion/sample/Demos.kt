/*
 * raven-motion sample.
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.ravenos.motion.sample

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import dev.ravenos.motion.MotionRole
import dev.ravenos.motion.MotionScheme
import dev.ravenos.motion.WeaveSpringConfig
import dev.ravenos.motion.rememberWeaveSpring
import dev.ravenos.motion.rememberWeaveSpringGroup
import dev.ravenos.motion.weaveSpring
import dev.ravenos.motion.weaveStaggerDelayMillis
import dev.ravenos.motion.weaveTween
import kotlinx.coroutines.delay

@Composable
private fun DemoCard(title: String, subtitle: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

private val inbox = listOf("Homelab backup finished", "Agent: 3 tasks done", "Pixel 10 synced", "Pixel 10 battery 82%", "New build ready")

/** Rows slide and fade in on weave's stagger, via animateFloatAsState + weaveSpring. */
@Composable
fun ListEnterDemo() {
    var generation by remember { mutableIntStateOf(0) }
    DemoCard("List item enter", "Expressive spatial spring for slide, effects spring for fade, weave stagger.") {
        key(generation) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                inbox.forEachIndexed { index, label -> EnteringRow(index, inbox.size, label) }
            }
        }
        FilledTonalButton(onClick = { generation++ }) { Text("Replay") }
    }
}

@Composable
private fun EnteringRow(index: Int, count: Int, label: String) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(weaveStaggerDelayMillis(index, count))
        shown = true
    }
    val offset by animateFloatAsState(if (shown) 0f else 40f, weaveSpring(MotionRole.SpatialDefault, MotionScheme.Expressive))
    val alpha by animateFloatAsState(if (shown) 1f else 0f, weaveSpring(MotionRole.EffectsDefault))
    Surface(
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth().graphicsLayer {
            translationY = offset.dp.toPx()
            this.alpha = alpha
        },
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(28.dp)) {}
            Spacer(Modifier.size(12.dp))
            Text(label, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** A bottom sheet whose height is a slow spatial spring; tap fast to interrupt mid-flight. */
@Composable
fun SheetDemo() {
    var expanded by remember { mutableStateOf(false) }
    DemoCard("Sheet expand", "Tap repeatedly: each reversal keeps the sheet's momentum (velocity-preserving retarget).") {
        val height by animateDpAsState(if (expanded) 240.dp else 64.dp, weaveSpring(MotionRole.SpatialSlow, MotionScheme.Expressive))
        val corner by animateDpAsState(if (expanded) 28.dp else 16.dp, weaveSpring(MotionRole.SpatialSlow))
        val bodyAlpha by animateFloatAsState(if (expanded) 1f else 0f, weaveTween(durationMillis = 180, delayMillis = if (expanded) 80 else 0))
        Box(Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.BottomCenter) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(topStart = corner, topEnd = corner, bottomStart = 12.dp, bottomEnd = 12.dp),
                modifier = Modifier.fillMaxWidth().height(height).clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { expanded = !expanded },
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        shape = RoundedCornerShape(2.dp),
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.align(Alignment.CenterHorizontally).size(width = 32.dp, height = 4.dp),
                    ) {}
                    Text("Agent sheet", style = MaterialTheme.typography.titleSmall)
                    Column(Modifier.graphicsLayer { alpha = bodyAlpha }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Springs come from weave-motion in Rust.")
                        Text("Height: spatial slow, expressive scheme.")
                        Text("Text: weave tween, ease-in-out.")
                    }
                }
            }
        }
    }
}

/** A mascot-like blob: frame-driven springs stepped together in one native call per frame. */
@Composable
fun MascotBounceDemo() {
    var happy by remember { mutableStateOf(false) }
    // [0] = jump offset in dp, [1] = squash (1 = round). One JNI call per frame for both.
    val body = rememberWeaveSpringGroup(
        floatArrayOf(0f, 1f),
        WeaveSpringConfig.forRole(MotionRole.SpatialFast, MotionScheme.Expressive),
    )
    // Declarative frame-driven spring: follows `happy`.
    val grow = rememberWeaveSpring(if (happy) 1.15f else 1f, MotionRole.SpatialFast, MotionScheme.Expressive)
    val primary = MaterialTheme.colorScheme.primary
    val eye = MaterialTheme.colorScheme.onPrimary

    DemoCard("Mascot bounce", "Tap the blob to kick it: velocity injected into springs at rest.") {
        Box(Modifier.fillMaxWidth().height(170.dp), contentAlignment = Alignment.BottomCenter) {
            Canvas(
                Modifier.size(110.dp)
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0.5f, 1f)
                        translationY = body[0].dp.toPx()
                        val squash = body[1]
                        scaleY = squash * grow.value
                        scaleX = (2f - squash) * grow.value
                    }
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        body.retarget(0, 0f, velocity = -900f) // jump up (dp/s)
                        body.retarget(1, 1f, velocity = 5f) // stretch, then wobble back
                    },
            ) {
                val w = size.width
                val h = size.height
                drawRoundRect(primary, topLeft = Offset(0f, h * 0.1f), size = Size(w, h * 0.9f), cornerRadius = CornerRadius(w * 0.42f))
                val eyeY = h * 0.45f
                val eyeH = if (happy) h * 0.06f else h * 0.16f
                for (x in listOf(w * 0.34f, w * 0.66f)) {
                    drawRoundRect(eye, topLeft = Offset(x - w * 0.05f, eyeY - eyeH / 2), size = Size(w * 0.1f, eyeH), cornerRadius = CornerRadius(w * 0.05f))
                }
            }
        }
        Button(onClick = { happy = !happy }) { Text(if (happy) "Calm down" else "Make it happy") }
    }
}
