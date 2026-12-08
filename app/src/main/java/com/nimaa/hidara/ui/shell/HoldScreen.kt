package com.nimaa.hidara.ui.shell

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nimaa.hidara.R
import com.nimaa.hidara.data.hold.Hold
import com.nimaa.hidara.ui.components.Mark
import com.nimaa.hidara.ui.theme.hidara

/**
 * Covers everything while hidara is switched off from the server: the owner's words when there
 * are any, only the mark when there aren't. Back leaves the app as usual.
 */
@Composable
fun HoldScreen(hold: Hold) {
    val context = LocalContext.current
    Box(
        Modifier.fillMaxSize().background(hidara.bg0).systemBarsPadding().padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Mark(size = 64.dp)
            if (hold.title.isNotBlank()) {
                Spacer(Modifier.height(24.dp))
                Text(
                    hold.title,
                    color = hidara.fg0,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
            }
            if (hold.message.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(hold.message, color = hidara.fg1, fontSize = 16.sp, lineHeight = 23.sp, textAlign = TextAlign.Center)
            }
            val until = hold.until
            if (until != null && (hold.title.isNotBlank() || hold.message.isNotBlank())) {
                Spacer(Modifier.height(16.dp))
                val time = if (DateUtils.isToday(until)) {
                    DateFormat.getTimeFormat(context).format(until)
                } else {
                    DateUtils.formatDateTime(context, until, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL)
                }
                Text(stringResource(R.string.hold_back_around, time), color = hidara.fg2, fontSize = 13.sp)
            }
        }
    }
}
