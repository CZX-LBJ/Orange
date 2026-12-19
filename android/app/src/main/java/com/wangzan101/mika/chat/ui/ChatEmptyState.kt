// Modified by Orange contributors for 1.0.8-orange.9. Original Mika code: Apache-2.0. Orange changes: MIT.
package com.wangzan101.mika.chat.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.assistant.live.HandsFree
import com.wangzan101.mika.assistant.live.VoiceTurns
import com.wangzan101.mika.settings.RecommendedTask
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaMotion
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalTime

/**
 * 空对话：原生的橘子与声波徽标、时段问候与引导标题，以及柔和卡片承载的三条可点示例。
 * 键盘弹起或高度局促时自动收起示例并收紧留白，保持居中且不裁切；点示例把提示词填进输入框。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EmptyState(
    conversation: String?,
    modifier: Modifier = Modifier,
    reduceMotion: Boolean = false,
    /** 输入框此刻有焦点:失焦的那一刻示例就回来,不等收键盘的动画放完。 */
    fieldFocused: Boolean = false,
    onPick: (RecommendedTask) -> Unit,
) {
    val c = MikaTheme.colors
    val context = LocalContext.current
    val voice by HandsFree.state.collectAsState()
    val hour = remember(conversation) { LocalTime.now().hour }
    // 每次打开一个空对话换一组
    val seed = remember(conversation) { System.nanoTime() }
    val ideas by produceState(emptyList<Idea>(), seed) {
        value = withContext(Dispatchers.IO) { loadEmptyIdeas(context, kotlin.random.Random(seed)) }
    }
    // 键盘动画的目标高度:开始收起时它先变 0(焦点还在),示例跟着这一刻回来,和收键盘的动画一起放
    val keyboardStaying = WindowInsets.imeAnimationTarget.getBottom(LocalDensity.current) > 0
    val typing = fieldFocused && keyboardStaying

    val entrance = remember(conversation, reduceMotion) { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(conversation, reduceMotion) {
        if (reduceMotion) entrance.snapTo(1f)
        else entrance.animateTo(1f, tween(240, easing = MikaMotion.Decelerate))
    }

    BoxWithConstraints(
        modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val compact = maxHeight < 420.dp
        val tight = maxHeight < 250.dp
        val showEmblem = maxHeight >= 180.dp
        val emblemSize = when {
            tight -> 52.dp
            compact -> 62.dp
            else -> 76.dp
        }
        val showIdeas = !typing && !tight && ideas.isNotEmpty()

        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = if (compact) 12.dp else 20.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (showEmblem) {
                OrangeVoiceEmblem(
                    size = emblemSize,
                    modifier = Modifier.graphicsLayer {
                        val p = entrance.value
                        alpha = p
                        val scale = 0.92f + 0.08f * p
                        scaleX = scale
                        scaleY = scale
                    },
                )
                Spacer(Modifier.height(if (compact) 12.dp else 18.dp))
            }

            Text(
                text = when (voice) {
                    VoiceTurns.Mode.Wake -> stringResource(R.string.orange_wake_hint)
                    VoiceTurns.Mode.Continuous -> stringResource(R.string.orange_listening_hint)
                    else -> ChatCopy.greeting(hour)
                },
                style = if (compact) MikaType.Caption else MikaType.BodyStrong,
                color = c.ink2,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(bottom = 4.dp),
            )
            Text(
                text = ChatCopy.EMPTY_PROMPT,
                style = if (compact) MikaType.Title else MikaType.LargeTitle,
                color = c.ink,
                textAlign = TextAlign.Center,
            )

            AnimatedVisibility(
                visible = showIdeas,
                enter = if (reduceMotion) EnterTransition.None
                else fadeIn(tween(220, easing = MikaMotion.Decelerate)) +
                    expandVertically(tween(240, easing = MikaMotion.Decelerate)),
                exit = if (reduceMotion) ExitTransition.None
                else fadeOut(tween(140)) +
                    shrinkVertically(tween(200, easing = MikaMotion.Decelerate)),
            ) {
                SuggestionList(
                    ideas = ideas,
                    modifier = Modifier.padding(top = if (compact) 18.dp else 26.dp),
                    onPick = { idea ->
                        idea.promoId?.let { PromoSeen.mark(context, it) }
                        onPick(idea.task)
                    },
                )
            }
        }
    }
}

/**
 * 原生 Canvas 绘制的橘子与语音声波徽标：温润焦橙果身、柔光高光、斜生绿叶与居中五段声波。
 * 随浅色暖象牙与深色可可底自动适配明暗层次，不依赖位图资源。
 */
@Composable
private fun OrangeVoiceEmblem(size: Dp, modifier: Modifier = Modifier) {
    val c = MikaTheme.colors
    val dark = c.isDark
    val bodyLight = if (dark) Color(0xFFFF914D) else Color(0xFFF4813A)
    val bodyMid = if (dark) Color(0xFFE96525) else Color(0xFFD95311)
    val bodyDeep = if (dark) Color(0xFFAA3308) else Color(0xFF9C2F06)
    val leafFill = if (dark) Color(0xFF56B87A) else Color(0xFF2D7D4B)
    val leafVein = if (dark) Color(0xFF9BE0B2) else Color(0xFF7CC495)
    val stemColor = if (dark) Color(0xFFA07855) else Color(0xFF6B482C)
    val waveColor = Color.White

    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height

        // 柔和底晕，让徽标在暖象牙/可可底上自然浮起
        val fruitCenter = Offset(w * 0.50f, h * 0.57f)
        val fruitRx = w * 0.37f
        val fruitRy = h * 0.34f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(c.accent.copy(alpha = if (dark) 0.22f else 0.14f), Color.Transparent),
                center = fruitCenter,
                radius = w * 0.50f,
            ),
            radius = w * 0.50f,
            center = fruitCenter,
        )

        // 果身（微扁橘形）
        val bodyTopLeft = Offset(fruitCenter.x - fruitRx, fruitCenter.y - fruitRy)
        val bodySize = Size(fruitRx * 2f, fruitRy * 2f)
        drawOval(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.0f to bodyLight,
                    0.56f to bodyMid,
                    1.0f to bodyDeep,
                ),
                center = Offset(fruitCenter.x - fruitRx * 0.28f, fruitCenter.y - fruitRy * 0.32f),
                radius = fruitRx * 1.45f,
            ),
            topLeft = bodyTopLeft,
            size = bodySize,
        )

        // 顶部左侧温润高光弧
        drawArc(
            color = Color.White.copy(alpha = if (dark) 0.22f else 0.30f),
            startAngle = 205f,
            sweepAngle = 52f,
            useCenter = false,
            topLeft = Offset(bodyTopLeft.x + fruitRx * 0.22f, bodyTopLeft.y + fruitRy * 0.16f),
            size = Size(fruitRx * 1.15f, fruitRy * 1.05f),
            style = Stroke(width = w * 0.032f, cap = StrokeCap.Round),
        )

        // 果蒂短枝
        val stemPath = Path().apply {
            moveTo(w * 0.50f, h * 0.25f)
            cubicTo(w * 0.50f, h * 0.19f, w * 0.47f, h * 0.15f, w * 0.44f, h * 0.12f)
        }
        drawPath(
            path = stemPath,
            color = stemColor,
            style = Stroke(width = w * 0.036f, cap = StrokeCap.Round),
        )

        // 舒展橘叶
        val leafPath = Path().apply {
            moveTo(w * 0.51f, h * 0.23f)
            cubicTo(w * 0.55f, h * 0.09f, w * 0.72f, h * 0.07f, w * 0.78f, h * 0.17f)
            cubicTo(w * 0.71f, h * 0.27f, w * 0.58f, h * 0.28f, w * 0.51f, h * 0.23f)
            close()
        }
        drawPath(path = leafPath, color = leafFill)

        // 叶脉细线
        val veinPath = Path().apply {
            moveTo(w * 0.53f, h * 0.22f)
            cubicTo(w * 0.60f, h * 0.18f, w * 0.67f, h * 0.17f, w * 0.73f, h * 0.17f)
        }
        drawPath(
            path = veinPath,
            color = leafVein.copy(alpha = 0.65f),
            style = Stroke(width = w * 0.018f, cap = StrokeCap.Round),
        )

        // 橘身居中的五段语音声波
        val barWeights = floatArrayOf(0.34f, 0.68f, 1.0f, 0.68f, 0.34f)
        val barWidth = w * 0.044f
        val barGap = w * 0.040f
        val maxBarHeight = h * 0.25f
        val totalWaveW = barWeights.size * barWidth + (barWeights.size - 1) * barGap
        val startX = fruitCenter.x - totalWaveW / 2f
        val barRadius = CornerRadius(barWidth / 2f, barWidth / 2f)

        barWeights.forEachIndexed { index, weight ->
            val bh = maxBarHeight * weight
            val bx = startX + index * (barWidth + barGap)
            val by = fruitCenter.y - bh / 2f
            drawRoundRect(
                color = waveColor.copy(alpha = if (index == 2) 0.96f else 0.86f),
                topLeft = Offset(bx, by),
                size = Size(barWidth, bh),
                cornerRadius = barRadius,
            )
        }
    }
}

/** 单张暖色卡片承载示例列表，无嵌套边框；每条保持 48dp 无障碍触控高度。 */
@Composable
private fun SuggestionList(
    ideas: List<Idea>,
    onPick: (Idea) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MikaTheme.colors
    Column(
        modifier
            .widthIn(max = 360.dp)
            .fillMaxWidth()
            .clip(MikaShapes.Card)
            .background(c.surface)
            .border(1.dp, c.edge, MikaShapes.Card),
    ) {
        ideas.forEachIndexed { index, idea ->
            if (index > 0) {
                HorizontalDivider(
                    modifier = Modifier.padding(start = 52.dp, end = 14.dp),
                    thickness = 0.5.dp,
                    color = c.hair,
                )
            }
            IdeaRow(idea) { onPick(idea) }
        }
    }
}

/** 一条示例：48dp 触控高度，左侧淡强调色图标块，正文单行省略，右侧轻箭头提示可点。 */
@Composable
private fun IdeaRow(idea: Idea, onClick: () -> Unit) {
    val c = MikaTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("empty-idea"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(c.accentSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(idea.icon, null, Modifier.size(16.dp), tint = c.accent)
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = idea.task.title,
            style = MikaType.Body,
            color = c.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Icon(MikaIcons.Chevron, null, Modifier.size(14.dp), tint = c.ink3)
    }
}

// ---------- 一问一答 ----------
