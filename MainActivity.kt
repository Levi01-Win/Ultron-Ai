package com.darkshadow.ultron

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = null
    private var speechRecognizer: SpeechRecognizer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)
        setContent {
            UltronAppScreen(
                onSpeak = { text -> tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ultron_utt") },
                onStartSpeech = { continuous, wakeWord, onResult, onStatus ->
                    startVoiceCapture(continuous, wakeWord, onResult, onStatus)
                },
                onStopSpeech = {
                    speechRecognizer?.destroy()
                    speechRecognizer = null
                }
            )
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.US
            tts?.setPitch(0.85f)
        }
    }

    private fun startVoiceCapture(
        continuousWake: Boolean,
        wakeWord: String,
        onCommand: (String) -> Unit,
        onStatus: (String) -> Unit
    ) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onStatus("Microphone permission required")
            return
        }
        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    onStatus(if (continuousWake) "Standby · Say \"$wakeWord\"" else "Listening...")
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(error: Int) {
                    if (continuousWake) {
                        startVoiceCapture(true, wakeWord, onCommand, onStatus)
                    } else {
                        onStatus("Idle")
                    }
                }
                override fun onResults(results: Bundle?) {
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (spoken.isBlank()) {
                        if (continuousWake) startVoiceCapture(true, wakeWord, onCommand, onStatus)
                        return
                    }
                    if (continuousWake) {
                        val normalized = spoken.lowercase()
                        val target = wakeWord.lowercase().trim()
                        val idx = normalized.indexOf(target)
                        if (idx >= 0) {
                            val remainder = spoken.substring(idx + target.length).trim()
                            if (remainder.isNotBlank()) {
                                onCommand(remainder)
                            } else {
                                startVoiceCapture(false, wakeWord, onCommand, onStatus)
                            }
                        } else {
                            startVoiceCapture(true, wakeWord, onCommand, onStatus)
                        }
                    } else {
                        onStatus("Idle")
                        onCommand(spoken)
                    }
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
            startListening(intent)
        }
    }

    override fun onDestroy() {
        speechRecognizer?.destroy()
        tts?.shutdown()
        super.onDestroy()
    }
}

@Composable
fun UltronAppScreen(
    onSpeak: (String) -> Unit,
    onStartSpeech: (Boolean, String, (String) -> Unit, (String) -> Unit) -> Unit,
    onStopSpeech: () -> Unit
) {
    val context = LocalContext.current
    val storage = remember { UltronStorage(context) }
    val scope = rememberCoroutineScope()

    var history by remember { mutableStateOf(storage.getHistory()) }
    var memories by remember { mutableStateOf(storage.getMemories()) }
    var wakeWord by remember { mutableStateOf(storage.wakeWord) }
    var wakeArmed by remember { mutableStateOf(storage.continuousWake) }
    var statusText by remember { mutableStateOf("Idle") }
    var inputText by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onStartSpeech(wakeArmed, wakeWord, { cmd ->
                inputText = ""
                scope.launch {
                    storage.appendHistory("user", cmd)
                    history = storage.getHistory()
                    statusText = "Thinking..."
                    val res = UltronAiClient.ask(cmd, storage)
                    if (!res.memoryKey.isNullOrBlank() && !res.memoryValue.isNullOrBlank()) {
                        storage.saveMemory(res.memoryKey, res.memoryValue)
                        memories = storage.getMemories()
                    }
                    val actionNote = if (!res.actionType.isNullOrBlank()) {
                        UltronActionRouter.executeAction(context, res.actionType, res.actionPayload.orEmpty())
                    } else null
                    val finalReply = if (actionNote != null) "${res.reply} ($actionNote)" else res.reply
                    storage.appendHistory("assistant", finalReply)
                    history = storage.getHistory()
                    statusText = "Idle"
                    onSpeak(res.reply)
                }
            }, { st -> statusText = st })
        }
    }

    fun sendPrompt(prompt: String) {
        if (prompt.isBlank()) return
        scope.launch {
            storage.appendHistory("user", prompt)
            history = storage.getHistory()
            statusText = "Thinking..."
            val res = UltronAiClient.ask(prompt, storage)
            if (!res.memoryKey.isNullOrBlank() && !res.memoryValue.isNullOrBlank()) {
                storage.saveMemory(res.memoryKey, res.memoryValue)
                memories = storage.getMemories()
            }
            val actionNote = if (!res.actionType.isNullOrBlank()) {
                UltronActionRouter.executeAction(context, res.actionType, res.actionPayload.orEmpty())
            } else null
            val finalReply = if (actionNote != null) "${res.reply} ($actionNote)" else res.reply
            storage.appendHistory("assistant", finalReply)
            history = storage.getHistory()
            statusText = "Idle"
            onSpeak(res.reply)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF07080A))
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("ULTRON", color = Color(0xFFF1F5F9), fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    wakeArmed = !wakeArmed
                    storage.continuousWake = wakeArmed
                    if (wakeArmed) {
                        micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    } else {
                        onStopSpeech()
                        statusText = "Idle"
                    }
                }) {
                    Text(if (wakeArmed) "Wake Armed" else "Arm Wake", color = Color(0xFFEF4444))
                }
                TextButton(onClick = { showSettings = !showSettings }) {
                    Text(if (showSettings) "Console" else "Settings", color = Color(0xFF94A3B8))
                }
            }
        }

        if (showSettings) {
            var apiKey by remember { mutableStateOf(storage.apiKey) }
            var provider by remember { mutableStateOf(storage.provider) }
            var model by remember { mutableStateOf(storage.modelId) }

            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 12.dp)) {
                OutlinedTextField(
                    value = wakeWord,
                    onValueChange = { wakeWord = it; storage.wakeWord = it },
                    label = { Text("Custom Wake Word") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = provider,
                    onValueChange = { provider = it; storage.provider = it },
                    label = { Text("AI Provider (gemini or openrouter)") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it; storage.modelId = it },
                    label = { Text("Model ID") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it; storage.apiKey = it },
                    label = { Text("API Key (stored locally)") },
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Local Memory Vault (${memories.size} items)", color = Color(0xFFF1F5F9), fontWeight = FontWeight.SemiBold)
                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(memories) { m ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("${m.key}: ${m.value}", color = Color(0xFFCBD5E1), modifier = Modifier.weight(1f))
                            TextButton(onClick = { storage.deleteMemory(m.key); memories = storage.getMemories() }) {
                                Text("Delete", color = Color(0xFFEF4444))
                            }
                        }
                    }
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        modifier = Modifier
                            .size(96.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF14171F))
                            .border(2.dp, Color(0xFFEF4444), CircleShape)
                            .clickable { micPermLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("SPEAK", color = Color(0xFFF1F5F9), fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(statusText, color = Color(0xFF94A3B8), fontSize = 13.sp)
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(history) { item ->
                    val isUser = item.role == "user"
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isUser) Color(0xFF14171F) else Color(0xFF0E1014))
                            .border(1.dp, Color(0xFF222630), RoundedCornerShape(10.dp))
                            .padding(12.dp)
                    ) {
                        Text(
                            text = "${if (isUser) "You" else "ULTRON"}: ${item.text}",
                            color = Color(0xFFF1F5F9),
                            fontSize = 14.sp
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = { Text("Command ULTRON...") },
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = { val txt = inputText; inputText = ""; sendPrompt(txt) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                ) {
                    Text("Send")
                }
            }
        }
    }
}
