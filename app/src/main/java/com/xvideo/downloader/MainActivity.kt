package com.xvideo.downloader

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.xvideo.downloader.parser.ParseResult
import com.xvideo.downloader.parser.TweetParser
import com.xvideo.downloader.ui.VideoCard
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 从其他 App「分享」链接进来时，预填输入框
        val sharedText = if (intent?.action == Intent.ACTION_SEND) {
            intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        } else ""

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                MainScreen(initialInput = sharedText)
            }
        }
    }
}

/** 单条卡片在列表里的状态 */
sealed interface CardState {
    data class Loading(val url: String) : CardState
    data class Success(val result: ParseResult) : CardState
    data class Failed(val url: String, val message: String) : CardState
}

@Composable
fun MainScreen(initialInput: String) {
    var input by remember { mutableStateOf(initialInput) }
    var cards by remember { mutableStateOf<List<CardState>>(emptyList()) }
    var parsing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text(
            "X 视频下载器",
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(bottom = 12.dp)
        )

        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
            label = { Text("粘贴分享链接（每行一个，支持多条）") },
            placeholder = { Text("https://x.com/xxx/status/123...") }
        )

        Button(
            onClick = {
                parsing = true
                scope.launch {
                    val urls = input.lines()
                        .map { it.trim() }
                        .filter { it.startsWith("http") }
                        .distinct()
                    // 先放入占位的 Loading 卡片
                    cards = urls.map { CardState.Loading(it) }
                    urls.forEach { url ->
                        val idx = cards.indexOfFirst { it is CardState.Loading && it.url == url }
                        cards = cards.toMutableList().also {
                            it[idx] = try {
                                CardState.Success(TweetParser.parse(url))
                            } catch (e: Exception) {
                                CardState.Failed(url, e.message ?: "解析失败")
                            }
                        }
                    }
                    parsing = false
                }
            },
            enabled = !parsing && input.isNotBlank(),
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
        ) {
            Text(if (parsing) "解析中…" else "解析")
        }

        if (cards.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("粘贴 X/Twitter 分享链接开始解析", color = Color.Gray)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(cards) { card ->
                    when (card) {
                        is CardState.Loading -> Card(Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text("  解析中：${card.url}", maxLines = 1)
                            }
                        }
                        is CardState.Failed -> Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Text(card.url, maxLines = 1, style = MaterialTheme.typography.labelSmall)
                                Text("解析失败：${card.message}", color = MaterialTheme.colorScheme.error)
                            }
                        }
                        is CardState.Success -> VideoCard(card.result)
                    }
                }
            }
        }
    }
}
