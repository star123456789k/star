package com.prism.music.custom

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.prism.music.ui.components.PrismSheet
import kotlinx.coroutines.launch

/**
 * 한국 사용자·무료 티어용 내장 검색·탐색 전용 프록시 설정 바텀시트.
 * HTTP / SOCKS5 주소·포트·인증 정보를 직접 입력하고 즉시 연결 테스트를 수행할 수 있습니다.
 */
@Composable
fun CustomProxySheet(
    enableOnSave: Boolean = false,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val current = CustomProxyManager.rememberProxyConfig()
    val scope = rememberCoroutineScope()

    var protocol by remember(current) { mutableStateOf(current.protocol) }
    var host by remember(current) { mutableStateOf(current.host) }
    var portText by remember(current) { mutableStateOf(current.port.toString()) }
    var username by remember(current) { mutableStateOf(current.username) }
    var password by remember(current) { mutableStateOf(current.password) }
    var showPassword by remember { mutableStateOf(false) }

    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<CustomProxyManager.ProxyTestResult?>(null) }

    val parsedPort = portText.trim().toIntOrNull() ?: -1
    val candidate = CustomProxyManager.ProxyConfig(
        enabled = if (enableOnSave) true else current.enabled,
        protocol = protocol,
        host = host,
        port = parsedPort.coerceIn(1, 65535),
        username = username,
        password = password,
    )
    val portValid = parsedPort in 1..65535
    val canTestOrSave = host.trim().isNotBlank() && portValid && candidate.isAddressValid()

    val cs = MaterialTheme.colorScheme

    PrismSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = CircleShape,
                    color = cs.primaryContainer,
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = null,
                        tint = cs.onPrimaryContainer,
                        modifier = Modifier.padding(8.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "검색·탐색 전용 프록시",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "검색과 홈·탐색만 경유하고 오디오는 직접 연결돼요",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = cs.surfaceContainerHigh,
                border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "한국 무료 티어·지역 제한 우회용 기능입니다. Proton VPN 등 사용 중인 프록시 서버의 주소와 포트를 직접 입력해 주세요. 음원 스트리밍과 다운로드에는 프록시가 적용되지 않아 재생 속도가 유지됩니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                )
            }

            // 프로토콜 선택 (HTTP / SOCKS5)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CustomProxyManager.ProxyProtocol.entries.forEach { proto ->
                    val selected = protocol == proto
                    Surface(
                        onClick = {
                            val oldDefault = protocol.defaultPort.toString()
                            protocol = proto
                            if (portText.isBlank() || portText.trim() == oldDefault) {
                                portText = proto.defaultPort.toString()
                            }
                            testResult = null
                        },
                        shape = CircleShape,
                        color = if (selected) cs.primaryContainer else cs.surfaceContainerHigh,
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) cs.primary else cs.outlineVariant.copy(alpha = 0.5f),
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .testTag("proxy_proto_${proto.name.lowercase()}"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = proto.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // 호스트 + 포트 입력
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it; testResult = null },
                    label = { Text("프록시 호스트") },
                    placeholder = { Text("예: 127.0.0.1") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .weight(1.65f)
                        .testTag("proxy_host_input"),
                )
                OutlinedTextField(
                    value = portText,
                    onValueChange = { raw ->
                        portText = raw.filter { it.isDigit() }.take(5)
                        testResult = null
                    },
                    label = { Text("포트") },
                    placeholder = { Text(protocol.defaultPort.toString()) },
                    singleLine = true,
                    isError = portText.isNotBlank() && !portValid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .weight(0.85f)
                        .testTag("proxy_port_input"),
                )
            }

            // 선택 인증 정보 (아이디 / 비밀번호)
            OutlinedTextField(
                value = username,
                onValueChange = { username = it; testResult = null },
                label = { Text("사용자 이름 (선택)") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("proxy_username_input"),
            )

            OutlinedTextField(
                value = password,
                onValueChange = { password = it; testResult = null },
                label = { Text("비밀번호 (선택)") },
                singleLine = true,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Text(
                            text = if (showPassword) "숨김" else "보기",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("proxy_password_input"),
            )

            // 연결 테스트 결과 배지
            AnimatedVisibility(visible = testResult != null) {
                val res = testResult
                if (res != null) {
                    val isOk = res is CustomProxyManager.ProxyTestResult.Success
                    val containerColor = if (isOk) cs.primaryContainer.copy(alpha = 0.72f) else cs.errorContainer.copy(alpha = 0.78f)
                    val contentColor = if (isOk) cs.onPrimaryContainer else cs.onErrorContainer
                    val text = when (res) {
                        is CustomProxyManager.ProxyTestResult.Success -> res.message
                        is CustomProxyManager.ProxyTestResult.Failure -> res.reason
                    }
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = containerColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("proxy_test_result"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = if (isOk) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = contentColor,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = text,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = contentColor,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(2.dp))

            // 하단 액션 버튼: 연결 테스트 + 저장
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilledTonalButton(
                    onClick = {
                        if (testing) return@FilledTonalButton
                        testing = true
                        testResult = null
                        scope.launch {
                            testResult = CustomProxyManager.testConnection(
                                candidate.copy(port = parsedPort.coerceAtLeast(0)),
                            )
                            testing = false
                        }
                    },
                    enabled = !testing && host.trim().isNotBlank() && portValid,
                    shape = CircleShape,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("proxy_test_button"),
                ) {
                    if (testing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("테스트 중…")
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("연결 테스트")
                    }
                }

                Button(
                    onClick = {
                        val saveEnabled = if (enableOnSave || !current.enabled) true else current.enabled
                        CustomProxyManager.updateConfig(
                            context,
                            candidate.copy(enabled = saveEnabled),
                        )
                        onDismiss()
                    },
                    enabled = canTestOrSave,
                    shape = CircleShape,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("proxy_save_button"),
                ) {
                    Text(if (enableOnSave || !current.enabled) "저장하고 켜기" else "저장")
                }
            }
        }
    }
}
