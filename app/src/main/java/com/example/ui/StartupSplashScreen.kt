package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
fun StartupSplashScreen(
  statusText: String = "Preparing your workspace…",
  subText: String = "Syllabus, daily planner, timed mocks & cloud sync",
  modifier: Modifier = Modifier,
) {
  val bg = MaterialTheme.colorScheme.background
  val mint = MaterialTheme.colorScheme.primaryContainer
  val primary = MaterialTheme.colorScheme.primary
  val secondary = MaterialTheme.colorScheme.secondary

  Surface(modifier = modifier.fillMaxSize(), color = bg) {
    Box(
      modifier =
        Modifier.fillMaxSize()
          .background(
            Brush.verticalGradient(
              colors = listOf(mint.copy(alpha = 0.55f), bg, bg)
            )
          )
          .safeDrawingPadding()
          .padding(horizontal = 28.dp, vertical = 32.dp)
          .testTag("startup_splash_screen"),
    ) {
      Column(
        modifier = Modifier.align(Alignment.Center).widthIn(max = 360.dp).fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        Surface(
          shape = CircleShape,
          color = mint.copy(alpha = 0.65f),
          border = BorderStroke(1.dp, primary.copy(alpha = 0.16f)),
          modifier = Modifier.size(96.dp),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Box(
              modifier =
                Modifier.size(72.dp)
                  .clip(RoundedCornerShape(22.dp))
                  .background(Brush.linearGradient(colors = listOf(primary, secondary))),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = "S",
                style = MaterialTheme.typography.headlineLarge,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimary,
              )
            }
          }
        }

        Spacer(Modifier.height(22.dp))

        Text(
          text = "SSC Master Hub",
          style = MaterialTheme.typography.headlineMedium,
          fontFamily = FontFamily.Serif,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onBackground,
          textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(6.dp))

        Text(
          text = "Complete SSC Exam Preparation",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(28.dp))

        LinearProgressIndicator(
          modifier =
            Modifier.fillMaxWidth(0.72f)
              .height(6.dp)
              .clip(RoundedCornerShape(99.dp)),
          color = primary,
          trackColor = mint,
        )

        Spacer(Modifier.height(14.dp))

        Text(
          text = statusText,
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.Medium,
          color = MaterialTheme.colorScheme.onBackground,
          textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(4.dp))

        Text(
          text = subText,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
        )
      }

      Surface(
        modifier = Modifier.align(Alignment.BottomCenter),
        shape = RoundedCornerShape(99.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
          horizontalArrangement = Arrangement.Center,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "CGL · CHSL · MTS · CPO · GD · Steno · JE",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium,
          )
        }
      }
    }
  }
}
