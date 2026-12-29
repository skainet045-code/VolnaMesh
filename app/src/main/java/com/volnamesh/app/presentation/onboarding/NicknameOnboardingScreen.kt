package com.volnamesh.app.presentation.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.volnamesh.app.core.identity.NicknamePolicy

@Composable
fun NicknameOnboardingScreen(
    initialNickname: String = "",
    onCreateIdentity: (String) -> Unit
) {
    var nickname by remember { mutableStateOf(initialNickname) }
    val normalized = NicknamePolicy.normalize(nickname)
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                "ТВОЙ ПРОФИЛЬ VOLNAMESH",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.secondary
            )
            Text(
                "Начни с ника",
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                "Регистрация без телефона, почты, SMS и пароля. Ключ аккаунта будет создан прямо на этом устройстве.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp, bottom = 24.dp)
            )
            OutlinedTextField(
                value = nickname,
                onValueChange = { nickname = it.take(NicknamePolicy.MAX_LENGTH + 4) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Ник") },
                placeholder = { Text("Например, Volna_01") },
                singleLine = true,
                supportingText = {
                    Text("2–24 символа: буквы, цифры, _ или -. Ник не является паролем.")
                },
                isError = nickname.isNotBlank() && normalized == null
            )
            Button(
                onClick = { normalized?.let(onCreateIdentity) },
                enabled = normalized != null,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Создать профиль")
            }
            Text(
                "Твой публичный ключ будет идентификатором. Ник может совпадать у разных людей.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp)
            )
        }
    }
}
