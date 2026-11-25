package com.prism.music.custom

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prism.music.ui.screens.settings.ChoiceRow
import com.prism.music.ui.theme.LocalContainer
import kotlinx.coroutines.launch

object AiTranslationSettingsUi {

    @Composable
    fun AiTranslationSection() {
        val context = LocalContext.current
        val container = LocalContainer.current
        val scope = rememberCoroutineScope()

        remember(context) { AiTranslationConfigStore.getConfig(context) }
        val engine by AiTranslationConfigStore.engineFlow.collectAsState()
        val config by AiTranslationConfigStore.configFlow.collectAsState()

        // 1. 번역 엔진 선택 (Google 번역 / AI 번역)
        ChoiceRow(
            title = "번역 엔진",
            options = TranslationEngine.entries,
            selected = engine,
            label = { it.label },
            info = if (engine == TranslationEngine.AI) "OpenAI 호환 API 또는 Google Gemini를 통한 고품질 번역" else "기존 Google 웹 번역을 사용합니다",
            onSelect = { AiTranslationConfigStore.setEngine(context, it) }
        )

        // 2. AI 번역 선택 시 상세 설정 패널 표시
        if (engine == TranslationEngine.AI) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f), RoundedCornerShape(16.dp))
                    .padding(14.dp)
            ) {
                Text(
                    text = "AI 번역 API 설정",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = 6.dp)
                )

                // API 형식 선택
                ChoiceRow(
                    title = "API 형식",
                    options = AiProvider.entries,
                    selected = config.provider,
                    label = { it.label },
                    onSelect = { newProvider ->
                        val defaultEndpoint = if (newProvider == AiProvider.OPENAI) AiConfig.DEFAULT_OPENAI_ENDPOINT else AiConfig.DEFAULT_GEMINI_ENDPOINT
                        val defaultModel = if (newProvider == AiProvider.OPENAI) AiConfig.DEFAULT_OPENAI_MODEL else AiConfig.DEFAULT_GEMINI_MODEL
                        AiTranslationConfigStore.saveConfig(
                            context,
                            config.copy(
                                provider = newProvider,
                                endpoint = if (config.endpoint == AiConfig.DEFAULT_OPENAI_ENDPOINT || config.endpoint == AiConfig.DEFAULT_GEMINI_ENDPOINT || config.endpoint.isBlank() || (newProvider == AiProvider.GEMINI && !config.endpoint.contains(":generateContent"))) defaultEndpoint else config.endpoint,
                                model = if (config.model == AiConfig.DEFAULT_OPENAI_MODEL || config.model == AiConfig.DEFAULT_GEMINI_MODEL || config.model == "gemini-2.5-flash" || config.model.isBlank()) defaultModel else config.model
                            )
                        )
                    }
                )

                Spacer(Modifier.height(8.dp))

                // API Base URL
                OutlinedTextField(
                    value = config.endpoint,
                    onValueChange = { AiTranslationConfigStore.saveConfig(context, config.copy(endpoint = it)) },
                    label = { Text("API Base URL") },
                    placeholder = {
                        Text(if (config.provider == AiProvider.OPENAI) AiConfig.DEFAULT_OPENAI_ENDPOINT else AiConfig.DEFAULT_GEMINI_ENDPOINT)
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )

                val currentDefaultEndpoint = if (config.provider == AiProvider.OPENAI) AiConfig.DEFAULT_OPENAI_ENDPOINT else AiConfig.DEFAULT_GEMINI_ENDPOINT
                if (config.endpoint.isNotBlank() && config.endpoint != currentDefaultEndpoint) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = {
                            AiTranslationConfigStore.saveConfig(context, config.copy(endpoint = currentDefaultEndpoint))
                        }) {
                            Text("기본 URL로 복원", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                } else {
                    Spacer(Modifier.height(4.dp))
                }

                // API Key (비밀번호 마스킹)
                var keyVisible by remember { mutableStateOf(false) }
                OutlinedTextField(
                    value = config.apiKey,
                    onValueChange = { AiTranslationConfigStore.saveConfig(context, config.copy(apiKey = it)) },
                    label = { Text("API Key") },
                    placeholder = { Text(if (config.provider == AiProvider.OPENAI) "sk-..." else "AIzaSy...") },
                    singleLine = true,
                    visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = { keyVisible = !keyVisible }) {
                            Text(
                                text = if (keyVisible) "숨김" else "보기",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )

                Spacer(Modifier.height(8.dp))

                // 모델명
                OutlinedTextField(
                    value = config.model,
                    onValueChange = { AiTranslationConfigStore.saveConfig(context, config.copy(model = it)) },
                    label = { Text("모델명") },
                    placeholder = {
                        Text(if (config.provider == AiProvider.OPENAI) AiConfig.DEFAULT_OPENAI_MODEL else AiConfig.DEFAULT_GEMINI_MODEL)
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )

                val currentDefaultModel = if (config.provider == AiProvider.OPENAI) AiConfig.DEFAULT_OPENAI_MODEL else AiConfig.DEFAULT_GEMINI_MODEL
                if (config.model.isNotBlank() && config.model != currentDefaultModel) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = {
                            AiTranslationConfigStore.saveConfig(context, config.copy(model = currentDefaultModel))
                        }) {
                            Text("기본 모델로 복원", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                } else {
                    Spacer(Modifier.height(4.dp))
                }

                // 커스텀 프롬프트
                OutlinedTextField(
                    value = config.prompt,
                    onValueChange = { AiTranslationConfigStore.saveConfig(context, config.copy(prompt = it)) },
                    label = { Text("커스텀 프롬프트 ({target_lang} 치환)") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = {
                        AiTranslationConfigStore.saveConfig(context, config.copy(prompt = AiConfig.DEFAULT_PROMPT))
                    }) {
                        Text("기본 프롬프트로 복원", style = MaterialTheme.typography.labelMedium)
                    }
                }

                Spacer(Modifier.height(10.dp))

                // 연결 테스트 버튼 및 상태 결과
                var testing by remember { mutableStateOf(false) }
                var testResult by remember { mutableStateOf<String?>(null) }
                var testSuccess by remember { mutableStateOf(false) }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = {
                            if (config.apiKey.isBlank()) {
                                testResult = "API Key를 먼저 입력해 주세요."
                                testSuccess = false
                                return@Button
                            }
                            testing = true
                            testResult = null
                            scope.launch {
                                val res = AiLyricsTranslator.testConnection(container.http, config)
                                testing = false
                                if (res.isSuccess) {
                                    testSuccess = true
                                    testResult = "연결 성공! 응답: ${res.getOrNull()}"
                                } else {
                                    testSuccess = false
                                    testResult = "연결 실패: ${res.exceptionOrNull()?.message}"
                                }
                            }
                        },
                        enabled = !testing && config.apiKey.isNotBlank(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        if (testing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.size(8.dp))
                            Text("테스트 중...")
                        } else {
                            Text("연결 테스트")
                        }
                    }
                }

                testResult?.let { msg ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                        color = if (testSuccess) Color(0xFF4CAF50) else MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 2.dp)
                    )
                }
            }
        }
    }
}
