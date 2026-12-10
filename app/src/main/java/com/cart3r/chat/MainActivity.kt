package com.cart3r.chat

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private const val BASE_URL = "http://127.0.0.1:3000"

private object Api {
    fun call(
        path: String,
        method: String = "GET",
        token: String? = null,
        body: JSONObject? = null
    ): JSONObject {
        val connection = (URL(BASE_URL + path).openConnection() as HttpURLConnection)
        connection.requestMethod = method
        connection.connectTimeout = 10000
        connection.readTimeout = 10000
        connection.setRequestProperty("Accept", "application/json")
        if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        return try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
            val result = JSONObject(text)
            if (code !in 200..299) {
                throw Exception(result.optString("error", "Ошибка сервера: $code"))
            }
            result
        } finally {
            connection.disconnect()
        }
    }
}

private data class ChatItem(
    val id: String,
    val title: String,
    val type: String
)

private data class MessageItem(
    val id: String,
    val sender: String,
    val text: String,
    val mine: Boolean
)

private val Background = Color(0xFF101820)
private val Panel = Color(0xFF17232E)
private val Blue = Color(0xFF2698E8)
private val TextMain = Color(0xFFEAF2F8)
private val TextMuted = Color(0xFF91A4B5)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("cart3r", MODE_PRIVATE)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Blue,
                    background = Background,
                    surface = Panel,
                    onBackground = TextMain,
                    onSurface = TextMain
                )
            ) {
                MessengerApp(
                    savedToken = prefs.getString("token", "") ?: "",
                    onSaveToken = { prefs.edit().putString("token", it).apply() }
                )
            }
        }
    }
}

@Composable
private fun MessengerApp(
    savedToken: String,
    onSaveToken: (String) -> Unit
) {
    var token by remember { mutableStateOf(savedToken) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var registering by remember { mutableStateOf(false) }
    var chats by remember { mutableStateOf(listOf<ChatItem>()) }
    var messages by remember { mutableStateOf(listOf<MessageItem>()) }
    var selected by remember { mutableStateOf<ChatItem?>(null) }
    var search by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf(JSONArray()) }
    var messageText by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun runTask(action: suspend () -> Unit) {
        scope.launch {
            loading = true
            try {
                action()
            } catch (e: Exception) {
                status = e.message ?: "Неизвестная ошибка"
            } finally {
                loading = false
            }
        }
    }

    fun loadChats() {
        runTask {
            val result = withContext(Dispatchers.IO) {
                Api.call("/api/conversations", token = token)
            }
            val array = result.optJSONArray("conversations") ?: JSONArray()
            chats = (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                ChatItem(
                    item.optString("id"),
                    item.optString("title").ifBlank {
                        if (item.optString("type") == "group") "Группа" else "Личный чат"
                    },
                    item.optString("type")
                )
            }
            status = ""
        }
    }

    fun loadMessages(chat: ChatItem) {
        runTask {
            val result = withContext(Dispatchers.IO) {
                Api.call("/api/conversations/${chat.id}/messages", token = token)
            }
            val array = result.optJSONArray("messages") ?: JSONArray()
            messages = (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                MessageItem(
                    item.optString("id"),
                    item.optString("displayName").ifBlank { item.optString("username") },
                    item.optString("text"),
                    item.optString("senderId") == currentUserId
                )
            }
        }
    }

    LaunchedEffect(token) {
        if (token.isNotBlank()) {
            while (true) {
                try {
                    val result = withContext(Dispatchers.IO) {
                        Api.call("/api/conversations", token = token)
                    }
                    val array = result.optJSONArray("conversations") ?: JSONArray()
                    chats = (0 until array.length()).mapNotNull { i ->
                        val item = array.optJSONObject(i) ?: return@mapNotNull null
                        ChatItem(
                            item.optString("id"),
                            item.optString("title").ifBlank {
                                if (item.optString("type") == "group") "Группа" else "Личный чат"
                            },
                            item.optString("type")
                        )
                    }
                    selected?.let { chat ->
                        val msgResult = withContext(Dispatchers.IO) {
                            Api.call("/api/conversations/${chat.id}/messages", token = token)
                        }
                        val arr = msgResult.optJSONArray("messages") ?: JSONArray()
                        messages = (0 until arr.length()).mapNotNull { i ->
                            val item = arr.optJSONObject(i) ?: return@mapNotNull null
                            MessageItem(
                                item.optString("id"),
                                item.optString("displayName").ifBlank { item.optString("username") },
                                item.optString("text"),
                                item.optString("senderId") == currentUserId
                            )
                        }
                    }
                } catch (_: Exception) { }
                delay(3000)
            }
        }
    }

    Column(
        Modifier.fillMaxSize().background(Background)
    ) {
        if (token.isBlank()) {
            AuthScreen(
                username = username,
                onUsername = { username = it },
                password = password,
                onPassword = { password = it },
                displayName = displayName,
                onDisplayName = { displayName = it },
                registering = registering,
                onToggle = { registering = !registering },
                loading = loading,
                status = status,
                onSubmit = {
                    runTask {
                        val body = JSONObject()
                            .put("username", username.trim())
                            .put("password", password)
                        if (registering) body.put("displayName", displayName.ifBlank { username })
                        val endpoint = if (registering) "/api/auth/register" else "/api/auth/login"
                        val result = withContext(Dispatchers.IO) {
                            Api.call(endpoint, "POST", body = body)
                        }
                        token = result.getString("token")
                        onSaveToken(token)
                        currentUserId = result.getJSONObject("user").getString("id")
                        status = ""
                    }
                }
            )
        } else if (selected == null) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().background(Panel).padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(42.dp).background(Blue, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("C", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 23.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("CART3R CHAT", fontWeight = FontWeight.Bold, fontSize = 19.sp)
                        Text("Мессенджер • онлайн", color = TextMuted, fontSize = 12.sp)
                    }
                    IconButton(onClick = {
                        token = ""
                        onSaveToken("")
                        selected = null
                    }) {
                        Icon(Icons.Default.Logout, contentDescription = "Выйти", tint = TextMuted)
                    }
                }

                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    placeholder = { Text("Поиск пользователей") },
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = {
                            runTask {
                                val result = withContext(Dispatchers.IO) {
                                    Api.call(
                                        "/api/users/search?q=${java.net.URLEncoder.encode(search, "UTF-8")}",
                                        token = token
                                    )
                                }
                                searchResults = result.optJSONArray("users") ?: JSONArray()
                            }
                        }) {
                            Icon(Icons.Default.Search, contentDescription = "Найти")
                        }
                    },
                    shape = RoundedCornerShape(24.dp)
                )

                if (searchResults.length() > 0) {
                    Text("Результаты поиска", Modifier.padding(horizontal = 16.dp), color = Blue)
                    LazyColumn(Modifier.heightIn(max = 220.dp)) {
                        items((0 until searchResults.length()).mapNotNull {
                            searchResults.optJSONObject(it)
                        }) { user ->
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    runTask {
                                        val body = JSONObject()
                                            .put("type", "direct")
                                            .put("members", JSONArray().put(user.getString("id")))
                                        val result = withContext(Dispatchers.IO) {
                                            Api.call("/api/conversations", "POST", token, body)
                                        }
                                        val chatJson = result.getJSONObject("conversation")
                                        selected = ChatItem(
                                            chatJson.getString("id"),
                                            user.optString("displayName"),
                                            "direct"
                                        )
                                        searchResults = JSONArray()
                                        search = ""
                                    }
                                }.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Avatar(user.optString("displayName"))
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(user.optString("displayName"), fontWeight = FontWeight.SemiBold)
                                    Text("@${user.optString("username")}", color = TextMuted, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Сообщения", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Spacer(Modifier.weight(1f))
                    Text("${chats.size} чатов", color = TextMuted, fontSize = 12.sp)
                }

                if (chats.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.Forum, null, tint = TextMuted, modifier = Modifier.size(48.dp))
                            Spacer(Modifier.height(10.dp))
                            Text("Пока нет чатов", color = TextMain)
                            Text("Найди пользователя через поиск выше", color = TextMuted, fontSize = 12.sp)
                        }
                    }
                } else {
                    LazyColumn {
                        items(chats) { chat ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable {
                                        selected = chat
                                        loadMessages(chat)
                                    }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Avatar(chat.title)
                                Spacer(Modifier.width(13.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(chat.title, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        if (chat.type == "group") "Группа" else "Личная переписка",
                                        color = TextMuted,
                                        fontSize = 12.sp
                                    )
                                }
                                Icon(Icons.Default.ChevronRight, null, tint = TextMuted)
                            }
                            HorizontalDivider(color = Color(0xFF243440))
                        }
                    }
                }
                if (status.isNotBlank()) {
                    Text(status, color = Color(0xFFFF7777), modifier = Modifier.padding(12.dp))
                }
            }
        } else {
            val chat = selected!!
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().background(Panel).padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { selected = null; messages = emptyList() }) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Назад")
                    }
                    Avatar(chat.title)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(chat.title, fontWeight = FontWeight.Bold)
                        Text("CART3R CHAT", color = TextMuted, fontSize = 11.sp)
                    }
                    IconButton(onClick = { status = "Звонки появятся в следующей версии" }) {
                        Icon(Icons.Default.Call, contentDescription = "Звонок", tint = Blue)
                    }
                    IconButton(onClick = { status = "Настройки чата появятся позже" }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Меню")
                    }
                }

                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                    reverseLayout = false
                ) {
                    items(messages) { msg ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = if (msg.mine) Arrangement.End else Arrangement.Start
                        ) {
                            Column(
                                Modifier.padding(vertical = 4.dp)
                                    .widthIn(max = 300.dp)
                                    .background(
                                        if (msg.mine) Color(0xFF174D70) else Panel,
                                        RoundedCornerShape(16.dp)
                                    )
                                    .padding(11.dp)
                            ) {
                                if (!msg.mine) {
                                    Text(msg.sender, color = Blue, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                                Text(msg.text, color = TextMain)
                            }
                        }
                    }
                }

                if (status.isNotBlank()) {
                    Text(status, color = Color(0xFFFF8888), modifier = Modifier.padding(horizontal = 12.dp))
                }

                Row(
                    Modifier.fillMaxWidth().background(Panel).padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = messageText,
                        onValueChange = { messageText = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Сообщение...") },
                        shape = RoundedCornerShape(24.dp),
                        maxLines = 4
                    )
                    Spacer(Modifier.width(6.dp))
                    IconButton(
                        onClick = {
                            val text = messageText.trim()
                            if (text.isNotEmpty()) {
                                runTask {
                                    withContext(Dispatchers.IO) {
                                        Api.call(
                                            "/api/conversations/${chat.id}/messages",
                                            "POST",
                                            token,
                                            JSONObject().put("text", text)
                                        )
                                    }
                                    messageText = ""
                                    val result = withContext(Dispatchers.IO) {
                                        Api.call("/api/conversations/${chat.id}/messages", token = token)
                                    }
                                    val arr = result.optJSONArray("messages") ?: JSONArray()
                                    messages = (0 until arr.length()).mapNotNull { i ->
                                        val item = arr.optJSONObject(i) ?: return@mapNotNull null
                                        MessageItem(
                                            item.optString("id"),
                                            item.optString("displayName").ifBlank { item.optString("username") },
                                            item.optString("text"),
                                            item.optString("senderId") == currentUserId
                                        )
                                    }
                                }
                            }
                        },
                        enabled = messageText.isNotBlank()
                    ) {
                        Icon(Icons.Default.Send, contentDescription = "Отправить", tint = Blue)
                    }
                }
            }
        }
    }
}

private var currentUserId: String = ""

@Composable
private fun Avatar(label: String) {
    Box(
        Modifier.size(48.dp).background(Color(0xFF245A7C), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label.take(1).uppercase().ifBlank { "C" },
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 19.sp
        )
    }
}

@Composable
private fun AuthScreen(
    username: String,
    onUsername: (String) -> Unit,
    password: String,
    onPassword: (String) -> Unit,
    displayName: String,
    onDisplayName: (String) -> Unit,
    registering: Boolean,
    onToggle: () -> Unit,
    loading: Boolean,
    status: String,
    onSubmit: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().background(Background).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            Modifier.size(82.dp).background(Blue, RoundedCornerShape(26.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text("C", color = Color.White, fontSize = 46.sp, fontWeight = FontWeight.Black)
        }
        Spacer(Modifier.height(18.dp))
        Text("CART3R CHAT", fontSize = 27.sp, fontWeight = FontWeight.Black)
        Text("ТВОЁ ОБЩЕНИЕ. ТВОИ ПРАВИЛА.", color = TextMuted, fontSize = 10.sp)
        Spacer(Modifier.height(30.dp))

        if (registering) {
            OutlinedTextField(
                value = displayName,
                onValueChange = onDisplayName,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Имя") },
                singleLine = true
            )
            Spacer(Modifier.height(10.dp))
        }

        OutlinedTextField(
            value = username,
            onValueChange = onUsername,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Username") },
            singleLine = true
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = password,
            onValueChange = onPassword,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Пароль") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            singleLine = true
        )
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = onSubmit,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            enabled = !loading && username.isNotBlank() && password.length >= 8
        ) {
            Text(if (loading) "Подождите..." else if (registering) "Создать аккаунт" else "Войти")
        }
        TextButton(onClick = onToggle) {
            Text(if (registering) "Уже есть аккаунт? Войти" else "Нет аккаунта? Регистрация")
        }
        if (status.isNotBlank()) {
            Text(status, color = Color(0xFFFF7777), fontSize = 13.sp)
        }
    }
}
