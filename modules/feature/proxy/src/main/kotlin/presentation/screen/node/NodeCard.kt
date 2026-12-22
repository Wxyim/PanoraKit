/*
 * This file is part of MonadBox - A customized edition of YumeBox.
 *
 * MonadBox is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 *
 * Copyright (c) YumeLira 2025 - 2026
 * Copyright (c) MonadBox Contributors 2026 - Present
 *
 */

package com.github.nomadboxlab.monadbox.presentation.screen.node

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import com.github.nomadboxlab.monadbox.core.model.Proxy
import com.github.nomadboxlab.monadbox.presentation.icon.MonadIcons
import com.github.nomadboxlab.monadbox.presentation.icon.monad.ArrowRight
import com.github.nomadboxlab.monadbox.presentation.icon.monad.BadgeDollarSign
import com.github.nomadboxlab.monadbox.presentation.icon.monad.Cancel
import com.github.nomadboxlab.monadbox.presentation.icon.monad.CircleGauge
import com.github.nomadboxlab.monadbox.presentation.icon.monad.Rocket
import com.github.nomadboxlab.monadbox.presentation.icon.monad.ShieldMinus
import com.github.nomadboxlab.monadbox.presentation.icon.monad.Speed
import com.github.nomadboxlab.monadbox.presentation.theme.AppSemanticColors
import com.github.nomadboxlab.monadbox.presentation.theme.LocalSemanticColors
import com.github.nomadboxlab.monadbox.presentation.theme.ProxyNodeCardLayoutDefaults
import com.github.nomadboxlab.monadbox.presentation.util.extractFlaggedName
import com.github.nomadboxlab.monadbox.presentation.util.extractNodeTags
import dev.oom_wg.purejoy.mlang.MLang
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.SinkFeedback
import top.yukonga.miuix.kmp.utils.pressable

internal object NodeCardDefaults {
    val CornerRadius = ProxyNodeCardLayoutDefaults.CornerRadius
    val PaddingHorizontal = ProxyNodeCardLayoutDefaults.PaddingHorizontal
    val PaddingVertical = ProxyNodeCardLayoutDefaults.PaddingVertical
    val CompactPaddingVertical = ProxyNodeCardLayoutDefaults.CompactPaddingVertical
    val TextSpacing = ProxyNodeCardLayoutDefaults.TextSpacing
    val LeadingContainerSize = ProxyNodeCardLayoutDefaults.LeadingContainerSize
    val LeadingContainerCornerRadius = ProxyNodeCardLayoutDefaults.LeadingContainerCornerRadius
    val LargeFlagSize = ProxyNodeCardLayoutDefaults.LargeFlagSize
    val InlineFlagSize = ProxyNodeCardLayoutDefaults.InlineFlagSize
    val ActionIconSize = ProxyNodeCardLayoutDefaults.ActionIconSize
    val ChevronIconSize = ProxyNodeCardLayoutDefaults.ChevronIconSize
    val ChipCornerRadius = ProxyNodeCardLayoutDefaults.ChipCornerRadius
    val ChipFontSize = ProxyNodeCardLayoutDefaults.ChipFontSize
    val ChipHorizontalPadding = ProxyNodeCardLayoutDefaults.ChipHorizontalPadding
    val ChipVerticalPadding = ProxyNodeCardLayoutDefaults.ChipVerticalPadding
    val MultiplierIconSize = ProxyNodeCardLayoutDefaults.MultiplierIconSize
    val SelectionBorderWidth = ProxyNodeCardLayoutDefaults.SelectionBorderWidth
    val ContentRowSpacing = ProxyNodeCardLayoutDefaults.ContentRowSpacing
    val TextColumnSpacing = ProxyNodeCardLayoutDefaults.TextColumnSpacing
    val TagRowHorizontalSpacing = ProxyNodeCardLayoutDefaults.TagRowHorizontalSpacing
    val TagRowVerticalSpacing = ProxyNodeCardLayoutDefaults.TagRowVerticalSpacing
    val MetricStartPadding = ProxyNodeCardLayoutDefaults.MetricStartPadding
    val MetricSpacing = ProxyNodeCardLayoutDefaults.MetricSpacing
    val CountryFlagCornerRadius = ProxyNodeCardLayoutDefaults.CountryFlagCornerRadius
    val MultiplierChipSpacing = ProxyNodeCardLayoutDefaults.MultiplierChipSpacing
}

private data class BuiltInNodeVisual(
    val icon: ImageVector,
    val iconTint: Color,
    val containerColor: Color,
)

@Composable
internal fun RotatingCircleGauge(
    isRotating: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = MiuixTheme.colorScheme.primary,
    contentDescription: String? = MLang.Proxy.Action.Test,
) {
    // Only spin while this node is actually being tested: an always-on infinite transition keeps a
    // frame callback alive on every idle card in the list.
    val rotation =
        if (isRotating) {
            val infiniteTransition = rememberInfiniteTransition(label = "circle_gauge_rotation")
            infiniteTransition.animateFloat(
                initialValue = 0f,
                targetValue = 360f,
                animationSpec =
                    infiniteRepeatable(
                        animation = tween(durationMillis = 1000, easing = LinearEasing)
                    ),
                label = "circle_gauge_rotation_value",
            )
        } else {
            null
        }

    Icon(
        imageVector = MonadIcons.CircleGauge,
        contentDescription = contentDescription,
        tint = tint,
        // The angle is read in the layer block, so a rotating frame updates the GPU transform
        // instead of recomposing the card.
        modifier =
            if (rotation != null) modifier.graphicsLayer { rotationZ = rotation.value }
            else modifier,
    )
}

@Composable
internal fun NodeSelectableCard(
    isSelected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    paddingVertical: Dp = NodeCardDefaults.PaddingVertical,
    interactionRole: Role = Role.RadioButton,
    onClickLabel: String? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(NodeCardDefaults.CornerRadius)
    val primary = MiuixTheme.colorScheme.primary
    val backgroundColor = MiuixTheme.colorScheme.background
    val borderColor = if (isSelected) primary.copy(alpha = 0.38f) else Color.Transparent

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .let {
                    if (onClick != null)
                        it.pressable(
                            interactionSource = interactionSource,
                            indication = SinkFeedback(),
                        )
                    else it
                }
                .clip(shape)
                .background(backgroundColor)
                .border(NodeCardDefaults.SelectionBorderWidth, borderColor, shape)
                .let {
                    when {
                        onClick == null -> it
                        interactionRole == Role.RadioButton ->
                            it.selectable(
                                selected = isSelected,
                                role = interactionRole,
                                interactionSource = interactionSource,
                                indication = null,
                                onClick = onClick,
                            )
                        else ->
                            it.clickable(
                                interactionSource = interactionSource,
                                indication = null,
                                role = interactionRole,
                                onClickLabel = onClickLabel,
                                onClick = onClick,
                            )
                    }
                }
                .padding(
                    horizontal = NodeCardDefaults.PaddingHorizontal,
                    vertical = paddingVertical,
                ),
        content = content,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NodeCard(
    proxy: Proxy,
    isSelected: Boolean,
    onClick: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
    isDelayTesting: Boolean = false,
    isThisProxyTesting: Boolean = false,
    onSingleNodeTestClick: (() -> Unit)? = null,
    showCountryFlag: Boolean = true,
    singleNodeTestEnabled: Boolean = true,
    interactionRole: Role = Role.RadioButton,
    onClickLabel: String? = null,
    actionChipLabel: String? = null,
) {
    val onCardClick =
        remember(proxy.name, onClick) { onClick?.let { click -> { click(proxy.name) } } }

    NodeSelectableCard(
        isSelected = isSelected,
        onClick = onCardClick,
        modifier = modifier,
        paddingVertical = NodeCardDefaults.CompactPaddingVertical,
        interactionRole = interactionRole,
        onClickLabel = onClickLabel,
    ) {
        val flagged = remember(proxy.name) { extractFlaggedName(proxy.name) }
        val tags = remember(proxy.name) { extractNodeTags(proxy.name) }
        val latencyVisual = proxyLatencyVisual(delay = proxy.delay, isTesting = isThisProxyTesting)
        val primary = MiuixTheme.colorScheme.primary

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NodeCardDefaults.ContentRowSpacing),
        ) {
            NodeLargeIcon(
                countryCode = flagged.countryCode.takeIf { showCountryFlag },
                proxyName = proxy.name,
                typeName = proxy.displayTypeName,
                isSelected = isSelected,
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(NodeCardDefaults.TextColumnSpacing),
            ) {
                Text(
                    text = flagged.displayName,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FlowRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement =
                            Arrangement.spacedBy(NodeCardDefaults.TagRowHorizontalSpacing),
                        verticalArrangement =
                            Arrangement.spacedBy(NodeCardDefaults.TagRowVerticalSpacing),
                    ) {
                        actionChipLabel?.let { label ->
                            NodeTagChip(
                                label = label,
                                textColor = primary,
                                backgroundColor = primary.copy(alpha = 0.16f),
                            )
                        }
                        NodeTagChip(label = proxy.displayTypeName)
                        tags.keywords.forEach { kw -> NodeTagChip(label = kw) }
                        tags.multiplier?.let { m -> if (m > 0f) NodeMultiplierChip(multiplier = m) }
                    }
                    Row(
                        modifier = Modifier.padding(start = NodeCardDefaults.MetricStartPadding),
                        horizontalArrangement =
                            Arrangement.spacedBy(NodeCardDefaults.MetricSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = latencyVisual.label,
                            style = MiuixTheme.textStyles.footnote1,
                            color = latencyVisual.color,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )

                        if (onSingleNodeTestClick != null && singleNodeTestEnabled) {
                            if (isThisProxyTesting) {
                                RotatingCircleGauge(
                                    isRotating = true,
                                    modifier = Modifier.size(NodeCardDefaults.ActionIconSize),
                                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            } else {
                                Icon(
                                    imageVector = MonadIcons.Speed,
                                    contentDescription = MLang.Proxy.Action.TestDelay,
                                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    modifier =
                                        Modifier.size(NodeCardDefaults.ActionIconSize)
                                            .clickable(
                                                interactionSource =
                                                    remember { MutableInteractionSource() },
                                                indication = null,
                                                role = Role.Button,
                                                onClick = onSingleNodeTestClick,
                                            ),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun NodeLargeIcon(
    countryCode: String?,
    proxyName: String,
    typeName: String,
    isSelected: Boolean,
) {
    val neutral = MiuixTheme.colorScheme.onSurface
    val semanticColors = LocalSemanticColors.current
    val builtInVisual =
        remember(proxyName, typeName, semanticColors) {
            resolveBuiltInNodeVisual(
                proxyName = proxyName,
                typeName = typeName,
                semanticColors = semanticColors,
            )
        }
    Box(
        modifier =
            Modifier.size(NodeCardDefaults.LeadingContainerSize)
                .clip(RoundedCornerShape(NodeCardDefaults.LeadingContainerCornerRadius))
                .background(
                    (builtInVisual?.containerColor ?: neutral).copy(
                        alpha = if (builtInVisual != null) 0.12f else 0.06f
                    )
                ),
        contentAlignment = Alignment.Center,
    ) {
        if (countryCode != null) {
            CountryFlagFilledIcon(
                countryCode = countryCode,
                size = NodeCardDefaults.LargeFlagSize,
                cornerRadius = NodeCardDefaults.CountryFlagCornerRadius,
            )
        } else if (builtInVisual != null) {
            Icon(
                imageVector = builtInVisual.icon,
                contentDescription = proxyName,
                tint = builtInVisual.iconTint,
                modifier = Modifier.size(NodeCardDefaults.LargeFlagSize),
            )
        } else {
            Text(
                text = typeName.take(2),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

private fun resolveBuiltInNodeVisual(
    proxyName: String,
    typeName: String,
    semanticColors: AppSemanticColors,
): BuiltInNodeVisual? {
    val normalizedName = proxyName.trim().uppercase()
    val normalizedType = typeName.trim().uppercase()
    return when {
        normalizedType == "DIRECT" || normalizedName == "DIRECT" || normalizedName == "直连" -> {
            BuiltInNodeVisual(
                icon = MonadIcons.ArrowRight,
                iconTint = semanticColors.success.foreground,
                containerColor = semanticColors.success.foreground,
            )
        }

        normalizedType == "REJECT" ||
            normalizedType == "REJECTDROP" ||
            normalizedName == "REJECT" ||
            normalizedName == "REJECT-DROP" ||
            normalizedName == "拦截" -> {
            BuiltInNodeVisual(
                icon = MonadIcons.ShieldMinus,
                iconTint = semanticColors.danger.foreground,
                containerColor = semanticColors.danger.foreground,
            )
        }

        normalizedType == "COMPATIBLE" ||
            normalizedName == "COMPATIBLE" ||
            normalizedName == "PROXY" -> {
            BuiltInNodeVisual(
                icon = MonadIcons.Rocket,
                iconTint = semanticColors.info.foreground,
                containerColor = semanticColors.info.foreground,
            )
        }

        normalizedType == "PASS" ||
            normalizedType == "PASSRULE" ||
            normalizedName == "PASS" ||
            normalizedName == "PASS-RULE" -> {
            BuiltInNodeVisual(
                icon = MonadIcons.Cancel,
                iconTint = semanticColors.neutral.foreground,
                containerColor = semanticColors.neutral.foreground,
            )
        }

        else -> null
    }
}

@Composable
private fun NodeTagChip(label: String, textColor: Color? = null, backgroundColor: Color? = null) {
    val primary = MiuixTheme.colorScheme.primary
    val resolvedTextColor = textColor ?: primary
    val resolvedBackgroundColor = backgroundColor ?: primary.copy(alpha = 0.1f)
    Text(
        text = label,
        style = MiuixTheme.textStyles.footnote1.copy(fontSize = NodeCardDefaults.ChipFontSize),
        color = resolvedTextColor,
        modifier =
            Modifier.clip(RoundedCornerShape(NodeCardDefaults.ChipCornerRadius))
                .background(resolvedBackgroundColor)
                .padding(
                    horizontal = NodeCardDefaults.ChipHorizontalPadding,
                    vertical = NodeCardDefaults.ChipVerticalPadding,
                ),
    )
}

@Composable
private fun NodeMultiplierChip(multiplier: Float) {
    val isHigh = multiplier >= 2.0f
    val primary = MiuixTheme.colorScheme.primary
    val danger = LocalSemanticColors.current.danger
    val chipBg = if (isHigh) danger.iconContainer else primary.copy(alpha = 0.1f)
    val chipColor = if (isHigh) danger.foreground else primary
    val label =
        if (multiplier == multiplier.toLong().toFloat()) "x${multiplier.toLong()}"
        else "x$multiplier"

    Row(
        modifier =
            Modifier.clip(RoundedCornerShape(NodeCardDefaults.ChipCornerRadius))
                .background(chipBg)
                .padding(
                    horizontal = NodeCardDefaults.ChipHorizontalPadding,
                    vertical = NodeCardDefaults.ChipVerticalPadding,
                ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NodeCardDefaults.MultiplierChipSpacing),
    ) {
        Icon(
            imageVector = MonadIcons.BadgeDollarSign,
            contentDescription = null,
            tint = chipColor,
            modifier = Modifier.size(NodeCardDefaults.MultiplierIconSize),
        )
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote1.copy(fontSize = NodeCardDefaults.ChipFontSize),
            color = chipColor,
        )
    }
}
