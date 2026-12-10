package com.cart3r.chat

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

private val NightBlue = Color(0xFF17212B)
private val HeaderBlue = Color(0xFF242F3D)
private val ChatBlue = Color(0xFF0E1621)
private val Incoming = Color(0xFF182533)
private val Outgoing = Color(0xFF2B5278)
private val Accent = Color(0xFF55A7E8)
private const val API = "http://127.0.0.1:3000"

private val worker = Executors.newSingleThreadExecutor()

private object Api {
    var token: String = ""

    fun request(method: String, route: String, body: JSONObject? = null, multipart: File? = null): JSONObject {
        val conn = (URL(API + route).openConnection() as HttpURLConnection)
        conn.requestMethod = method
        conn.connectTimeout = 10000
        conn.readTimeout = 15000
        conn.setRequestProperty("Accept", "application/json")
        if (token.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer $token")

        if (multipart != null) {
            val boundary = "----CART3R${UUID.randomUUID()}"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            DataOutputStream(conn.outputStream).use { out ->
                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"${multipart.name}\"\r\n")
                out.writeBytes("Content-Type: audio/mp4\r\n\r\n")
                multipart.inputStream().use { it.copyTo(out) }
                out.writeBytes("\r\n--$boundary--\r\n")
            }
        } else if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        }

        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
        conn.disconnect()
        val result = JSONObject(text)
        if (code !in 200..299) throw Exception(result.optString("error", "HTTP $code"))
        return result
    }
}

private data class ChatItem(val id: String, val title: String, val type: String = "direct", val last: String = "")
private data class ChatMessage(val id: String, val senderId: String, val text: String, val mediaUrl: String?, val time: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(36, 47, 61)
        window.navigationBarColor = android.graphics.Color.rgb(14, 22, 33)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = ChatBlue, surface = NightBlue)) {
                Cart3rApp()
            }
        }
    }
}

@Composable
private fun Cart3rApp() {
    val context = LocalContext.current
    var token by remember { mutableStateOf("") }
    var myId by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var registering by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var chats by remember { mutableStateOf(listOf<ChatItem>()) }
    var selected by remember { mutableStateOf<ChatItem?>(null) }
    var messages by remember { mutableStateOf(listOf<ChatMessage>()) }
    var searchOpen by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf(listOf<JSONObject>()) }
    var groupOpen by remember { mutableStateOf(false) }
    var groupName by remember { mutableStateOf("") }
    var groupMembers by remember { mutableStateOf(setOf<String>()) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var recording by remember { mutableStateOf(false) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var audioFile by remember { mutableStateOf<File?>(null) }
    var callState by remember { mutableStateOf("") }
    var callPeer by remember { mutableStateOf("") }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            try {
                val file = File(context.cacheDir, "voice_${System.currentTimeMillis()}.m4a")
                val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
                r.setAudioSource(MediaRecorder.AudioSource.MIC)
                r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setOutputFile(file.absolutePath)
                r.prepare(); r.start()
                recorder = r; audioFile = file; recording = true
            } catch (e: Exception) { error = e.message ?: "Ошибка записи" }
        } else error = "Разреши доступ к микрофону"
    }

    fun runTask(action: () -> Unit) {
        busy = true; error = ""
        worker.execute {
            try { action() }
            catch (e: Exception) { error = e.message ?: "Ошибка запроса" }
            finally { busy = false }
        }
    }

    fun loadChats() {
        runTask {
            val arr = Api.request("GET", "/api/conversations").optJSONArray("conversations") ?: JSONArray()
            val list = mutableListOf<ChatItem>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(ChatItem(o.optString("id"), o.optString("title").ifBlank { "Личный чат" }, o.optString("type")))
            }
            chats = list
        }
    }

    fun loadMessages(chat: ChatItem) {
        runTask {
            val arr = Api.request("GET", "/api/conversations/${chat.id}/messages").optJSONArray("messages") ?: JSONArray()
            val list = mutableListOf<ChatMessage>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(ChatMessage(o.optString("id"), o.optString("senderId"), o.optString("text"), o.optString("mediaUrl").takeIf { it.isNotBlank() }, o.optString("createdAt")))
            }
            messages = list
        }
    }

    fun searchUsers(q: String) {
        runTask {
            val arr = Api.request("GET", "/api/users/search?q=${java.net.URLEncoder.encode(q, "UTF-8")}").optJSONArray("users") ?: JSONArray()
            val found = mutableListOf<JSONObject>()
            for (i in 0 until arr.length()) found.add(arr.getJSONObject(i))
            searchResults = found
        }
    }

    fun sendText() {
        val chat = selected ?: return
        val text = input.trim()
        if (text.isEmpty()) return
        input = ""
        runTask {
            Api.request("POST", "/api/conversations/${chat.id}/messages", JSONObject().put("text", text))
            loadMessages(chat)
        }
    }

    fun sendVoice(file: File) {
        val chat = selected ?: return
        runTask {
            val uploaded = Api.request("POST", "/api/media", multipart = file)
            Api.request("POST", "/api/conversations/${chat.id}/messages", JSONObject().put("text", "").put("mediaUrl", uploaded.optString("url")))
            loadMessages(chat)
        }
    }

    fun createGroup() {
        val members = JSONArray()
        groupMembers.forEach { members.put(it) }
        runTask {
            Api.request("POST", "/api/groups", JSONObject().put("title", groupName).put("memberIds", members))
            groupOpen = false; groupName = ""; groupMembers = emptySet()
            loadChats()
        }
    }

    if (token.isBlank()) {
        Column(Modifier.fillMaxSize().background(ChatBlue).padding(24.dp), verticalArrangement = Arrangement.Center) {
            Text("CART3R CHAT", color = Accent, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(20.dp))
            if (registering) {
                OutlinedTextField(displayName, { displayName = it }, label = { Text("Имя") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(phone, { phone = it }, label = { Text("Телефон") }, modifier = Modifier.fillMaxWidth())
            }
            OutlinedTextField(username, { username = it }, label = { Text("@username") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(password, { password = it }, label = { Text("Пароль") }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            Button(onClick = {
                runTask {
                    val payload = JSONObject().put("username", username.removePrefix("@")).put("password", password)
                    val route = if (registering) {
                        payload.put("displayName", displayName).put("phone", phone)
                        "/api/auth/register"
                    } else "/api/auth/login"
                    val result = Api.request("POST", route, payload)
                    Api.token = result.getString("token"); token = Api.token
                    myId = result.getJSONObject("user").optString("id")
                    loadChats()
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(if (registering) "Создать аккаунт" else "Войти") }
            TextButton(onClick = { registering = !registering }) { Text(if (registering) "Уже есть аккаунт? Войти" else "Регистрация") }
            if (error.isNotBlank()) Text(error, color = Color.Red)
        }
        return
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = HeaderBlue, modifier = Modifier.width(290.dp)) {
                Spacer(Modifier.height(24.dp))
                Text(displayName.ifBlank { username }, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 18.dp))
                Text(phone.ifBlank { "@$username" }, color = Accent, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp))
                HorizontalDivider(color = Color.DarkGray, modifier = Modifier.padding(vertical = 8.dp))
                listOf("Новая группа", "Контакты", "Выйти").forEach { item ->
                    NavigationDrawerItem(
                        label = { Text(item, color = Color.White) },
                        selected = false,
                        onClick = {
                            scope.launch { drawerState.close() }
                            when (item) {
                                "Новая группа" -> { searchResults = emptyList(); groupOpen = true }
                                "Контакты" -> { searchResults = emptyList(); searchOpen = true }
                                "Выйти" -> { token = ""; Api.token = "" }
                            }
                        },
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )
                }
            }
        }
    ) {
        Column(Modifier.fillMaxSize().background(if (selected == null) NightBlue else ChatBlue)) {
            Row(Modifier.fillMaxWidth().background(HeaderBlue).height(58.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (selected == null) "☰" else "‹", color = Color.White, fontSize = 26.sp, modifier = Modifier.clickable {
                    if (selected != null) selected = null else scope.launch { drawerState.open() }
                })
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(selected?.title ?: "CART3R CHAT", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(if (selected == null) "Telegram Night Blue" else "в сети", color = Accent, fontSize = 12.sp)
                }
                if (selected == null) {
                    Text("✎", color = Accent, fontSize = 24.sp, modifier = Modifier.clickable { searchResults = emptyList(); searchOpen = true })
                } else {
                    Text("☎", color = Accent, fontSize = 22.sp, modifier = Modifier.clickable { callPeer = selected!!.title; callState = "Исходящий вызов" })
                }
            }

            if (selected == null) {
                LazyColumn(Modifier.weight(1f)) {
                    items(chats) { chat ->

                        Row(Modifier.fillMaxWidth().clickable { selected = chat; loadMessages(chat) }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(52.dp).background(Brush.linearGradient(listOf(Accent, Color(0xFF815ACB))), CircleShape), contentAlignment = Alignment.Center) {
                                Text(chat.title.take(1).uppercase(), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.width(13.dp))
                            Column(Modifier.weight(1f)) {
                                Text(chat.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                                Text(if (chat.type == "group") "Групповой чат" else "Личный чат", color = Color.LightGray, fontSize = 13.sp)
                            }
                        }
                        HorizontalDivider(color = Color(0xFF253341), thickness = 0.5.dp)
                    }
                }
            } else {
                LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(10.dp)) {
                    items(messages) { msg ->
                        val mine = msg.senderId == myId
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                            Column(Modifier.widthIn(max = 290.dp).padding(vertical = 3.dp).background(if (mine) Outgoing else Incoming, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 8.dp)) {
                                if (msg.text.isNotBlank()) Text(msg.text, color = Color.White)
                                if (msg.mediaUrl != null) {
                                    var playing by remember { mutableStateOf(false) }
                                    Text(if (playing) "⏹ Воспроизводится..." else "▶ Голосовое сообщение", color = Accent, modifier = Modifier.clickable {
                                        try {
                                            val player = MediaPlayer()
                                            player.setDataSource(API + msg.mediaUrl)
                                            player.setOnCompletionListener { playing = false }
                                            player.prepare(); player.start(); playing = true
                                        } catch (_: Exception) { error = "Ошибка аудио" }
                                    })
                                }
                                Row(Modifier.align(Alignment.End)) {
                                    Text(try { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date.from(java.time.Instant.parse(msg.time))) } catch (_: Exception) { "" }, color = Color.LightGray, fontSize = 10.sp)
                                    if (mine) Text("  ✓✓", color = Color(0xFF8CC7F4), fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().background(NightBlue).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (recording) "⏹" else "🎙", color = if (recording) Color.Red else Accent, fontSize = 24.sp, modifier = Modifier.clickable {
                        if (!recording) {
                            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                try {
                                    val file = File(context.cacheDir, "voice_${System.currentTimeMillis()}.m4a")
                                    val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
                                    r.setAudioSource(MediaRecorder.AudioSource.MIC)
                                    r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                                    r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                                    r.setOutputFile(file.absolutePath)
                                    r.prepare(); r.start()
                                    recorder = r; audioFile = file; recording = true
                                } catch (e: Exception) { error = e.message ?: "Ошибка записи" }
                            } else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                        } else {
                            try {
                                recorder?.stop(); recorder?.release(); recorder = null; recording = false
                                audioFile?.let { sendVoice(it) }
                            } catch (e: Exception) { error = e.message ?: "Запись не сохранена" }
                        }
                    })
                    Spacer(Modifier.width(8.dp))
                    OutlinedTextField(value = input, onValueChange = { input = it }, modifier = Modifier.weight(1f), placeholder = { Text("Сообщение") }, maxLines = 4)
                    Text("➤", color = Accent, fontSize = 24.sp, modifier = Modifier.clickable { sendText() }.padding(8.dp))
                }
            }
            if (error.isNotBlank()) Text(error, color = Color(0xFFFF7777), modifier = Modifier.padding(8.dp))
        }
    }

    if (searchOpen) {
        AlertDialog(
            onDismissRequest = { searchOpen = false },
            containerColor = HeaderBlue,
            title = { Text("Написать по телефону или нику", color = Color.White) },
            text = {
                Column {
                    OutlinedTextField(search, { search = it }, label = { Text("Телефон или @username") }, modifier = Modifier.fillMaxWidth())
                    Button(onClick = { searchUsers(search) }, modifier = Modifier.padding(top = 6.dp)) { Text("Найти") }
                    LazyColumn(Modifier.heightIn(max = 220.dp)) {
                        items(searchResults) { user ->
                            val uid = user.optString("id")
                            Row(Modifier.fillMaxWidth().clickable {
                                runTask {
                                    val c = Api.request("POST", "/api/conversations", JSONObject().put("userId", uid)).getJSONObject("conversation")
                                    val item = ChatItem(c.getString("id"), user.optString("displayName").ifBlank { user.optString("username") })
                                    searchOpen = false; loadChats(); selected = item; loadMessages(item)
                                }
                            }.padding(8.dp)) {
                                Text("${user.optString("displayName")} (@${user.optString("username")})", color = Color.White)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { searchOpen = false }) { Text("Закрыть") } }
        )
    }

    if (groupOpen) {
        AlertDialog(
            onDismissRequest = { groupOpen = false },
            containerColor = HeaderBlue,
            title = { Text("Новая группа", color = Color.White) },
            text = {
                Column {
                    OutlinedTextField(groupName, { groupName = it }, label = { Text("Название группы") })
                    OutlinedTextField(search, { search = it }, label = { Text("Поиск участников") })
                    Button(onClick = { searchUsers(search) }, modifier = Modifier.padding(top = 6.dp)) { Text("Найти") }
                    LazyColumn(Modifier.heightIn(max = 180.dp)) {
                        items(searchResults) { user ->
                            val uid = user.optString("id")
                            Row(Modifier.fillMaxWidth().clickable {
                                groupMembers = if (uid in groupMembers) groupMembers - uid else groupMembers + uid
                            }.padding(7.dp)) {
                                Text("@${user.optString("username")}", color = Color.White)
                                Spacer(Modifier.weight(1f))
                                Text(if (uid in groupMembers) "✓" else "+", color = Accent)
                            }
                        }
                    }
                    Text("Выбрано: ${groupMembers.size}", color = Color.LightGray)
                }
            },
            confirmButton = { TextButton(onClick = { createGroup() }) { Text("Создать") } },
            dismissButton = { TextButton(onClick = { groupOpen = false }) { Text("Отмена") } }
        )
    }

    if (callState.isNotBlank()) {
        AlertDialog(
            onDismissRequest = { callState = "" },
            containerColor = HeaderBlue,
            title = { Text(callState, color = Color.White) },
            text = { Text(callPeer, color = Color.LightGray) },
            confirmButton = { TextButton(onClick = { callState = "Разговор идёт…" }) { Text("Ответить") } },
            dismissButton = { TextButton(onClick = { callState = "" }) { Text("Завершить") } }
        )
    }
}
