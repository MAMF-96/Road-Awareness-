package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.ds.HudAlpha
import com.example.ui.ds.HudSpace
import com.example.ui.ds.components.HudButton
import com.example.ui.ds.components.HudButtonStyle
import com.example.ui.ds.components.HudCard
import com.example.ui.ds.components.HudMaterialKind
import com.example.ui.ds.components.HudText
import com.example.ui.ds.components.HudTextRole
import com.example.ui.ds.components.hudColors
import kotlinx.coroutines.launch

private val ONBOARDING_PAGES =
  listOf(
    R.string.onboarding_1_title to R.string.onboarding_1_body,
    R.string.onboarding_2_title to R.string.onboarding_2_body,
    R.string.onboarding_3_title to R.string.onboarding_3_body,
  )

/** First-run intro: 3 swipeable cards, Skip + Next/Done. Body scrolls inside the card so short landscape heights fit. */
@Composable
fun OnboardingOverlay(onFinish: () -> Unit, modifier: Modifier = Modifier) {
  val pager = rememberPagerState(pageCount = { ONBOARDING_PAGES.size })
  val scope = rememberCoroutineScope()
  val last = pager.currentPage == ONBOARDING_PAGES.lastIndex
  val c = hudColors()
  Box(
    modifier =
      modifier
        .background(MaterialTheme.colorScheme.scrim.copy(alpha = HudAlpha.strong))
        .pointerInput(Unit) { detectTapGestures {} }
        .windowInsetsPadding(WindowInsets.safeDrawing)
        .padding(HudSpace.lg)
        .testTag("onboarding_overlay"),
    contentAlignment = Alignment.Center,
  ) {
    HudCard(modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(), material = HudMaterialKind.SOLID) {
      Column(verticalArrangement = Arrangement.spacedBy(HudSpace.sm)) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp)) { page ->
          val (title, body) = ONBOARDING_PAGES[page]
          Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(HudSpace.sm),
          ) {
            HudText(stringResource(title), role = HudTextRole.TITLE, maxLines = Int.MAX_VALUE)
            HudText(stringResource(body), role = HudTextRole.BODY, color = c.onSurfaceSecondary, maxLines = Int.MAX_VALUE)
          }
        }
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          HudButton(
            text = stringResource(R.string.onboarding_skip),
            onClick = onFinish,
            style = HudButtonStyle.PLAIN,
            modifier = Modifier.testTag("onboarding_skip"),
          )
          val pageDesc = stringResource(R.string.onboarding_page_of, pager.currentPage + 1, ONBOARDING_PAGES.size)
          Row(
            modifier = Modifier.weight(1f).semantics { contentDescription = pageDesc },
            horizontalArrangement = Arrangement.Center,
          ) {
            repeat(ONBOARDING_PAGES.size) { i ->
              Box(
                Modifier.padding(horizontal = HudSpace.xs)
                  .size(HudSpace.sm)
                  .clip(CircleShape)
                  .background(if (i == pager.currentPage) c.accent else c.onSurfaceTertiary),
              )
            }
          }
          HudButton(
            text = stringResource(if (last) R.string.onboarding_done else R.string.onboarding_next),
            onClick = { if (last) onFinish() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
            modifier = Modifier.testTag("onboarding_next"),
          )
        }
      }
    }
  }
}
