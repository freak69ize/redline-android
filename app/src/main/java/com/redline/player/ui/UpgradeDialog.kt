package com.redline.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.redline.player.data.UpgradeOffer

@Composable
fun UpgradeDialog(
    offer: UpgradeOffer,
    onUpdate: () -> Unit,
    onLater: () -> Unit,
) {
    val updateFocus = remember { FocusRequester() }
    val selector = LocalSelectorColor.current
    LaunchedEffect(offer.versionName) {
        runCatching { updateFocus.requestFocus() }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.72f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .width(460.dp)
                .background(Color.Black, RoundedCornerShape(12.dp))
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Redline ${offer.versionName}", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(
                offer.notes,
                color = Color.White,
                fontSize = 14.sp,
                modifier = Modifier
                    .heightIn(max = 180.dp)
                    .verticalScroll(rememberScrollState()),
            )
            if (offer.downloading) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Downloading", color = Color.White, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text("${offer.percent}%", color = selector, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onUpdate,
                    enabled = !offer.downloading,
                    modifier = Modifier.focusRequester(updateFocus).tvFocus(ButtonShape),
                    shape = ButtonShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color.Black,
                        disabledContainerColor = Color.White.copy(alpha = 0.4f),
                        disabledContentColor = Color.Black,
                    ),
                ) { Text("Update") }
                Button(
                    onClick = onLater,
                    modifier = Modifier.tvFocus(ButtonShape),
                    shape = ButtonShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF1A1A1A),
                        contentColor = Color.White,
                    ),
                ) { Text("Later") }
            }
        }
    }
}
