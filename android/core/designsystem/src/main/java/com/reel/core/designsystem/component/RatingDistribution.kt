package com.reel.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reel.core.designsystem.theme.ReelColors
import com.reel.core.model.RatingDist

@Composable
fun RatingDistributionChart(
    dist: RatingDist,
    modifier: Modifier = Modifier
) {
    val rows = dist.asList()
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        rows.forEachIndexed { idx, pct ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "${5 - idx} 星",
                    fontSize = 11.sp,
                    color = ReelColors.Dim,
                    modifier = Modifier.width(24.dp)
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color(0x1AEFE7DA))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth((pct / 100f).coerceIn(0f, 1f))
                            .clip(RoundedCornerShape(3.dp))
                            .background(ReelColors.Lamp)
                    )
                }
                Text(
                    text = "$pct%",
                    fontSize = 11.sp,
                    color = ReelColors.Dim,
                    modifier = Modifier.width(30.dp)
                )
            }
        }
    }
}
