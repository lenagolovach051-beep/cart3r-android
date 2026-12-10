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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Bg = Color(0xFF17212B)
private val Header = Color(0xFF242F3D)
private val Incoming = Color(0xFF182533)
private val Outgoing = Color(0xFF2B5278)
private val Accent = Color(0xFF5288C1)
private val MainText = Color(0xFFE6EAF0)
private val Muted = Color(0xFF8A9AA9)

private const val API = "http://127.0.0.1:3000"

data class ChatItem(
    val id: String,
    val title: String,
    val preview: String = "Нет сообщений",
    val time: String = "",
    val type: String = "direct"
)

data class ChatMessage(
    val id: String,
    val senderId: String,
    val text: String,
    val time: String
)

data class FoundUser(
    val id: String,
    val username: String,
    val displayName: String
)

private fun apiRequest(
    method: String,
    endpoint: String,
    token: String? = null,
    body: JSONObject? = null
): JSONObject {
    val connection = URL(API + endpoint).openConnection() as HttpURLConnection
    connection.requestMethod = method
    connection.connectTimeout = 10000
    connection.readTimeout = 10000
    connection.setRequestProperty("Accept", "application/json")
    if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
    if (body != null) {
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.outputStream.use { it.write(body.toString().toByteArray()) }
    }
    val code = connection.responseCode
    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
    val response = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
    connection.disconnect()
    val json = JSONObject(response)
    if (code !in 200..299) {
        throw Exception(json.optString("error", "Ошибка сервера: $code"))
    }
    return json
}

private fun prettyTime(value: String): String {
    return try {
        val date = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.getDefault()).parse(
            value.substringBefore(".").removeSuffix("Z")
        )
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(date ?: Date())
    } catch (_: Exception) {
        ""
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(36, 47, 61)
        window.navigationBarColor = android.graphics.Color.rgb(23, 33, 43)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent,
                    background = Bg,
                    surface = Header,
                    onBackground = MainText,
                    onSurface = MainText
                )
            ) {
                MessengerApp()
            }
        }
    }
}

@Composable
private fun MessengerApp() {
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf<String?>(null) }
    var myId by remember { mutableStateOf("") }
    var myName by remember { mutableStateOf("") }
    var chats by remember { mutableStateOf(listOf<ChatItem>()) }
    var selected by remember { mutableStateOf<ChatItem?>(null) }
    var messages by remember { mutableStateOf(listOf<ChatMessage>()) }
    var input by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var searchText by remember { mutableStateOf("") }
    var foundUsers by remember { mutableStateOf(listOf<FoundUser>()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var registerMode by remember { mutableStateOf(false) }

    fun loadChats(currentToken: String) {
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    apiRequest("GET", "/api/conversations", currentToken)
                }
                val array = result.optJSONArray("conversations") ?: JSONArray()
                val list = mutableListOf<ChatItem>()
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    val id = item.optString("id")
                    val title = item.optString("title").ifBlank {
                        if (item.optString("type") == "group") "Группа" else "Личный чат"
                    }
                    var preview = "Нет сообщений"
                    var time = ""
                    try {
                        val response = withContext(Dispatchers.IO) {
                            apiRequest("GET", "/api/conversations/$id/messages?limit=1", currentToken)
                        }
                        val msgs = response.optJSONArray("messages") ?: JSONArray()
                        if (msgs.length() > 0) {
                            val last = msgs.getJSONObject(msgs.length() - 1)
                            preview = last.optString("text").ifBlank { "Медиафайл" }
                            time = prettyTime(last.optString("createdAt"))
                        }
                    } catch (_: Exception) {}
                    list.add(ChatItem(id, title, preview, time, item.optString("type")))
                }
                chats = list
            } catch (e: Exception) {
                error = e.message ?: "Не удалось загрузить чаты"
            }
        }
    }

    fun loadMessages(chat: ChatItem) {
        val currentToken = token ?: return
        scope.launch {
            try {
                val response = withContext(Dispatchers.IO) {
                    apiRequest("GET", "/api/conversations/${chat.id}/messages", currentToken)
                }
                val array = response.optJSONArray("messages") ?: JSONArray()
                messages = (0 until array.length()).map { i ->
                    val m = array.getJSONObject(i)
                    ChatMessage(
                        m.optString("id"),
                        m.optString("senderId"),
                        m.optString("text"),
                        prettyTime(m.optString("createdAt"))
                    )
                }
            } catch (e: Exception) {
                error = e.message ?: "Ошибка загрузки сообщений"
            }
        }
    }

    if (token == null) {
        AuthScreen(
            registerMode = registerMode,
            busy = busy,
            error = error,
            onModeChange = {
                registerMode = it
                error = ""
            },
            onSubmit = { username, displayName, password ->
                busy = true
                error = ""
                scope.launch {
                    try {
                        val body = JSONObject().put("username", username)
                            .put("password", password)
                        if (registerMode) body.put("displayName", displayName)
                        val result = withContext(Dispatchers.IO) {
                            apiRequest(
                                "POST",
                                if (registerMode) "/api/auth/register" else "/api/auth/login",
                                body = body
                            )
                        }
                        token = result.getString("token")
                        val user = result.getJSONObject("user")
                        myId = user.getString("id")
                        myName = user.optString("displayName", username)
                        loadChats(token!!)
                    } catch (e: Exception) {
                        error = e.message ?: "Не удалось войти"
                    } finally {
                        busy = false
                    }
                }
            }
        )
    } else if (selected == null) {
        ChatListScreen(
            name = myName,
            chats = chats,
            error = error,
            onRefresh = { loadChats(token!!) },
            onOpen = {
                selected = it
                messages = emptyList()
                loadMessages(it)
            },
            onSearch = {
                searchOpen = true
                searchText = ""
                foundUsers = emptyList()
                error = ""
            }
        )
    } else {
        ConversationScreen(
            chat = selected!!,
            messages = messages,
            myId = myId,
            input = input,
            error = error,
            onInput = { input = it },
            onBack = {
                selected = null
                input = ""
                error = ""
                loadChats(token!!)
            },
            onRefresh = { loadMessages(selected!!) },
            onSend = {
                val text = input.trim()
                val chat = selected!!
                if (text.isNotEmpty()) {
                    input = ""
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                apiRequest(
                                    "POST",
                                    "/api/conversations/${chat.id}/messages",
                                    token,
                                    JSONObject().put("text", text)
                                )
                            }
                            loadMessages(chat)
                        } catch (e: Exception) {
                            input = text
                            error = e.message ?: "Не удалось отправить"
                        }
                    }
                }
            }
        )
    }

    if (searchOpen) {
        AlertDialog(
            onDismissRequest = { searchOpen = false },
            containerColor = Header,
            title = { Text("Новый чат", color = MainText, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    OutlinedTextField(
                        value = searchText,
                        onValueChange = { searchText = it },
                        label = { Text("Username или имя") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = MainText,
                            unfocusedTextColor = MainText,
                            focusedBorderColor = Accent,
                            unfocusedBorderColor = Muted
                        )
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = {
                        val q = searchText.trim()
                        if (q.length >= 2) {
                            scope.launch {
                                try {
                                    val result = withContext(Dispatchers.IO) {
                                        apiRequest(
                                            "GET",
                                            "/api/users/search?q=${java.net.URLEncoder.encode(q, "UTF-8")}",
                                            token
                                        )
                                    }
                                    val array = result.optJSONArray("users") ?: JSONArray()
                                    foundUsers = (0 until array.length()).map { i ->
                                        val u = array.getJSONObject(i)
                                        FoundUser(
                                            u.optString("id"),
                                            u.optString("username"),
                                            u.optString("displayName")
                                        )
                                    }
                                } catch (e: Exception) {
                                    error = e.message ?: "Ошибка поиска"
                                }
                            }
                        }
                    }) {
                        Text("ПОИСК", color = Accent)
                    }
                    foundUsers.forEach { user ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                scope.launch {
                                    try {
                                        val result = withContext(Dispatchers.IO) {
                                            apiRequest(
                                                "POST",
                                                "/api/conversations",
                                                token,
                                                JSONObject()
                                                    .put("type", "direct")
                                                    .put("members", JSONArray().put(user.id))
                                            )
                                        }
                                        val c = result.getJSONObject("conversation")
                                        val chat = ChatItem(
                                            c.getString("id"),
                                            user.displayName.ifBlank { user.username }
                                        )
                                        searchOpen = false
                                        selected = chat
                                        messages = emptyList()
                                        loadMessages(chat)
                                    } catch (e: Exception) {
                                        error = e.message ?: "Не удалось создать чат"
                                    }
                                }
                            }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Avatar(user.displayName.ifBlank { user.username }, 44)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(user.displayName, color = MainText, fontWeight = FontWeight.SemiBold)
                                Text("@${user.username}", color = Muted, fontSize = 12.sp)
                            }
                        }
                    }
                    if (error.isNotBlank()) Text(error, color = Color(0xFFFF7777), fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { searchOpen = false }) {
                    Text("ЗАКРЫТЬ", color = Accent)
                }
            }
        )
    }
}

@Composable
private fun AuthScreen(
    registerMode: Boolean,
    busy: Boolean,
    error: String,
    onModeChange: (Boolean) -> Unit,
    onSubmit: (String, String, String) -> Unit
) {
    var username by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().background(Bg).padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("CART3R", color = Accent, fontSize = 34.sp, fontWeight = FontWeight.Black)
        Text("MESSENGER", color = Muted, fontSize = 12.sp, letterSpacing = 4.sp)
        Spacer(Modifier.height(32.dp))
        Text(if (registerMode) "Создать аккаунт" else "С возвращением", color = MainText, fontSize = 23.sp)
        Spacer(Modifier.height(20.dp))
        AuthField(username, { username = it }, "Username")
        if (registerMode) {
            Spacer(Modifier.height(10.dp))
            AuthField(displayName, { displayName = it }, "Имя")
        }
        Spacer(Modifier.height(10.dp))
        AuthField(password, { password = it }, "Пароль", true)
        if (error.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(error, color = Color(0xFFFF7777), fontSize = 13.sp)
        }
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = { onSubmit(username.trim(), displayName.trim(), password) },
            enabled = !busy && username.isNotBlank() && password.length >= 8,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Accent),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text(if (busy) "Подождите..." else if (registerMode) "ЗАРЕГИСТРИРОВАТЬСЯ" else "ВОЙТИ")
        }
        TextButton(onClick = { onModeChange(!registerMode) }) {
            Text(
                if (registerMode) "Уже есть аккаунт? Войти" else "Нет аккаунта? Регистрация",
                color = Accent
            )
        }
    }
}

@Composable
private fun AuthField(
    value: String,
    onValue: (String) -> Unit,
    label: String,
    password: Boolean = false
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = if (password) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = MainText,
            unfocusedTextColor = MainText,
            focusedBorderColor = Accent,
            unfocusedBorderColor = Muted,
            focusedLabelColor = Accent
        )
    )
}

@Composable
private fun ChatListScreen(
    name: String,
    chats: List<ChatItem>,
    error: String,
    onRefresh: () -> Unit,
    onOpen: (ChatItem) -> Unit,
    onSearch: () -> Unit
) {
    Scaffold(
        containerColor = Bg,
        floatingActionButton = {
            FloatingActionButton(
                onClick = onSearch,
                containerColor = Accent,
                contentColor = Color.White,
                shape = CircleShape
            ) {
                Text("✎", fontSize = 27.sp)
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                Modifier.fillMaxWidth().background(Header).padding(horizontal = 18.dp, vertical = 17.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("☰", color = Muted, fontSize = 22.sp)
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f)) {
                    Text("CART3R CHAT", color = MainText, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(name, color = Muted, fontSize = 12.sp)
                }
                TextButton(onClick = onRefresh) {
                    Text("↻", color = Accent, fontSize = 24.sp)
                }
            }
            if (error.isNotBlank()) {
                Text(error, color = Color(0xFFFF7777), modifier = Modifier.padding(12.dp))
            }
            if (chats.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("✉", fontSize = 48.sp, color = Muted)
                        Spacer(Modifier.height(8.dp))
                        Text("Пока нет чатов", color = MainText, fontSize = 17.sp)
                        Text("Нажми карандаш, чтобы начать общение", color = Muted, fontSize = 12.sp)
                    }
                }
            } else {
                LazyColumn {
                    items(chats, key = { it.id }) { chat ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable { onOpen(chat) }
                                .padding(horizontal = 15.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Avatar(chat.title, 54)
                            Spacer(Modifier.width(13.dp))
                            Column(Modifier.weight(1f)) {
                                Text(chat.title, color = MainText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(5.dp))
                                Text(chat.preview, color = Muted, fontSize = 13.sp, maxLines = 1)
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(chat.time, color = Muted, fontSize = 11.sp)
                        }
                        HorizontalDivider(color = Color(0xFF22303D), thickness = 0.5.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationScreen(
    chat: ChatItem,
    messages: List<ChatMessage>,
    myId: String,
    input: String,
    error: String,
    onInput: (String) -> Unit,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSend: () -> Unit
) {
    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(
            Modifier.fillMaxWidth().background(Header).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "‹",
                color = Accent,
                fontSize = 34.sp,
                modifier = Modifier.clickable { onBack() }.padding(horizontal = 8.dp)
            )
            Avatar(chat.title, 42)
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(chat.title, color = MainText, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("был(а) недавно", color = Muted, fontSize = 11.sp)
            }
            TextButton(onClick = onRefresh) { Text("↻", color = Accent, fontSize = 22.sp) }
        }

        if (error.isNotBlank()) {
            Text(error, color = Color(0xFFFF7777), fontSize = 12.sp, modifier = Modifier.padding(8.dp))
        }

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 9.dp),
            reverseLayout = false,
            contentPadding = PaddingValues(vertical = 12.dp)
        ) {
            items(messages, key = { it.id }) { message ->
                val mine = message.senderId == myId
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
                ) {
                    Column(
                        Modifier.widthIn(max = 300.dp)
                            .clip(
                                RoundedCornerShape(
                                    topStart = 16.dp, topEnd = 16.dp,
                                    bottomStart = if (mine) 16.dp else 4.dp,
                                    bottomEnd = if (mine) 4.dp else 16.dp
                                )
                            )
                            .background(if (mine) Outgoing else Incoming)
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(message.text, color = MainText, fontSize = 15.sp)
                        Spacer(Modifier.height(3.dp))
                        Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                            Text(message.time, color = Color(0xFFB4C7D8), fontSize = 10.sp)
                            if (mine) {
                                Spacer(Modifier.width(4.dp))
                                Text("✓✓", color = Color(0xFF9CC7E8), fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().background(Header).padding(horizontal = 9.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(22.dp)).background(Bg).padding(horizontal = 15.dp, vertical = 12.dp)
            ) {
                if (input.isEmpty()) Text("Сообщение...", color = Muted)
                BasicTextField(
                    value = input,
                    onValueChange = onInput,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = TextStyle(color = MainText, fontSize = 15.sp),
                    maxLines = 5
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(45.dp).clip(CircleShape).background(Accent).clickable { onSend() },
                contentAlignment = Alignment.Center
            ) {
                Text("➤", color = Color.White, fontSize = 21.sp)
            }
        }
    }
}

@Composable
private fun Avatar(title: String, size: Int) {
    val colors = listOf(
        Color(0xFF527DAA), Color(0xFF675A9C),
        Color(0xFF3B8C85), Color(0xFF9A6A55),
        Color(0xFF4775A0)
    )
    val index = (title.hashCode().toLong().let { kotlin.math.abs(it % colors.size) }).toInt()
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(
            Brush.linearGradient(listOf(colors[index], colors[(index + 2) % colors.size]))
        ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            title.trim().take(1).uppercase().ifBlank { "?" },
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = (size / 2.5).sp
        )
    }
}
