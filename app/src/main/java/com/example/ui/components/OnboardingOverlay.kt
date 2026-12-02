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
import com.example.ui.theme.GlassSurface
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
  Box(
    modifier =
      modifier
        .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f))
        .pointerInput(Unit) { detectTapGestures {} }
        .windowInsetsPadding(WindowInsets.safeDrawing)
        .padding(16.dp)
        .testTag("onboarding_overlay"),
    contentAlignment = Alignment.Center,
  ) {
    GlassSurface(modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth()) {
      Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp)) { page ->
          val (title, body) = ONBOARDING_PAGES[page]
          Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              stringResource(title),
              fontSize = 20.sp,
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.onSurface,
            )
            Text(stringResource(body), fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          TextButton(
            onClick = onFinish,
            modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).testTag("onboarding_skip"),
          ) { Text(stringResource(R.string.onboarding_skip)) }
          val pageDesc = stringResource(R.string.onboarding_page_of, pager.currentPage + 1, ONBOARDING_PAGES.size)
          Row(
            modifier = Modifier.weight(1f).semantics { contentDescription = pageDesc },
            horizontalArrangement = Arrangement.Center,
          ) {
            repeat(ONBOARDING_PAGES.size) { i ->
              Box(
                Modifier.padding(horizontal = 3.dp)
                  .size(8.dp)
                  .clip(CircleShape)
                  .background(
                    if (i == pager.currentPage) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f),
                  ),
              )
            }
          }
          TextButton(
            onClick = { if (last) onFinish() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
            modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).testTag("onboarding_next"),
          ) { Text(stringResource(if (last) R.string.onboarding_done else R.string.onboarding_next)) }
        }
      }
    }
  }
}
