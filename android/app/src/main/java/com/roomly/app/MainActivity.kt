package com.roomly.app

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID

private val Graphite = Color(0xFF100F12)
private val Panel = Color(0xFF1B171B)
private val PanelElevated = Color(0xFF241D23)
private val Cherry = Color(0xFF8D344E)
private val CherryLight = Color(0xFFB45B73)
private val TextPrimary = Color(0xFFF4EEF0)
private val Muted = Color(0xFFB0A2A8)
private val Hairline = Color(0xFF3A2C33)
private val http = OkHttpClient()

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { RoomlyApp() }
    }
}
private data class Session(val token:String, val username:String)
private data class Room(val id:String,val name:String,val provider:String,val videoId:String,
    val visibility:String,val playback:String,val position:Long,val revision:Long) {
    companion object {
        fun from(j:JSONObject)=Room(j.getString("id"),j.getString("name"),j.getString("provider"),
            j.getString("video_id"),j.getString("visibility"),j.optString("playback_state","paused"),j.optLong("position_ms"),j.optLong("revision"))
    }
}
private class RoomlyApi(base:String) {
    private val root=base.trim().trimEnd('/')
    private fun request(path:String,token:String?=null,body:JSONObject?=null):String {
        val b=Request.Builder().url(root+path)
        if(token!=null)b.header("Authorization","Bearer "+token)
        if(body!=null)b.post(body.toString().toRequestBody("application/json".toMediaType())) else b.get()
        http.newCall(b.build()).execute().use { r ->
            val text=r.body?.string().orEmpty()
            if(!r.isSuccessful) throw IOException(when(r.code){
                400->"Проверьте данные";401->"Неверный логин или пароль"
                403->"Проверка CAPTCHA не пройдена. Попробуйте ещё раз"
                409->"Email или имя пользователя уже заняты"
                429->"Слишком много попыток. Подождите";502->"Не удалось связаться с CAPTCHA"
                503->"CAPTCHA не настроена на сервере";else->"Ошибка сервера: "+r.code
            })
            return text
        }
    }
    fun auth(login:String,password:String):Session {
        val data=JSONObject().put("login",login).put("password",password)
        val j=JSONObject(request("/api/v1/auth/login",body=data))
        return Session(j.getString("access_token"),j.getJSONObject("user").getString("username"))
    }
    fun register(email:String,username:String,password:String,display:String,captchaToken:String):Session {
        val data=JSONObject().put("email",email).put("username",username).put("password",password)
            .put("display_name",display).put("captcha_token",captchaToken)
        val j=JSONObject(request("/api/v1/auth/register",body=data))
        return Session(j.getString("access_token"),j.getJSONObject("user").getString("username"))
    }
    fun rooms(token:String):List<Room> {
        val a=JSONArray(request("/api/v1/rooms",token))
        return (0 until a.length()).map { Room.from(a.getJSONObject(it)) }
    }
    fun create(token:String,name:String,provider:String,video:String)=Room.from(JSONObject(request("/api/v1/rooms",token,
        JSONObject().put("name",name).put("provider",provider).put("video_id",video).put("visibility","public"))))
    fun join(token:String,id:String){request("/api/v1/rooms/"+id+"/join",token,JSONObject())}
    fun socket(token:String,id:String,onEvent:(JSONObject)->Unit):WebSocket {
        val ws=root.replaceFirst("https://","wss://").replaceFirst("http://","ws://")
        val req=Request.Builder().url(ws+"/ws/rooms/"+id).header("Authorization","Bearer "+token).build()
        return http.newWebSocket(req,object:WebSocketListener(){
            override fun onMessage(webSocket:WebSocket,text:String){runCatching{JSONObject(text)}.getOrNull()?.let(onEvent)}
            override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?){onEvent(JSONObject().put("type","error").put("message",t.message?:"WebSocket error"))}
        })
    }
}
@Composable
private fun RoomlyApp() {
    val scope=rememberCoroutineScope()
    val api=remember { RoomlyApi(BuildConfig.API_BASE_URL) }
    var login by remember{mutableStateOf("")}; var username by remember{mutableStateOf("")}
    var display by remember{mutableStateOf("")}; var password by remember{mutableStateOf("")}
    var repeatPassword by remember{mutableStateOf("")}; var captchaToken by remember{mutableStateOf("")}
    var captchaEpoch by remember{mutableIntStateOf(0)}
    var registering by remember{mutableStateOf(false)}; var session by remember{mutableStateOf<Session?>(null)}
    var rooms by remember{mutableStateOf(emptyList<Room>())}; var selected by remember{mutableStateOf<Room?>(null)}
    var roomName by remember{mutableStateOf("")}; var provider by remember{mutableStateOf("youtube")}
    var video by remember{mutableStateOf("")}; var joinId by remember{mutableStateOf("")}
    var playback by remember{mutableStateOf("paused")}; var position by remember{mutableLongStateOf(0L)}; var playbackRevision by remember{mutableLongStateOf(0L)}
    var socket by remember{mutableStateOf<WebSocket?>(null)}
    var busy by remember{mutableStateOf(false)}; var error by remember{mutableStateOf("")}
    MaterialTheme(colorScheme=darkColorScheme(primary=CherryLight,onPrimary=Color.White,secondary=Cherry, onSecondary=Color.White,background=Graphite,surface=Panel,onSurface=TextPrimary,surfaceVariant=PanelElevated,onSurfaceVariant=Muted,outline=Hairline)) {
        Surface(Modifier.fillMaxSize(),color=Graphite) {
            if(session==null) {
                BoxWithConstraints(Modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter) {
                    val compact = maxHeight < 700.dp
                    Column(Modifier.fillMaxWidth().widthIn(max=440.dp).imePadding()
                        .verticalScroll(rememberScrollState()).padding(horizontal=22.dp, vertical=20.dp),
                        horizontalAlignment=Alignment.Start) {
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            Surface(shape=RoundedCornerShape(16.dp),color=Cherry,modifier=Modifier.size(46.dp)) {
                                Box(contentAlignment=Alignment.Center) { Text("R",fontSize=25.sp,color=TextPrimary) }
                            }
                            Column {
                                Text("ROOMLY",color=TextPrimary,letterSpacing=4.sp,fontSize=13.sp)
                                Text("КИНО ВМЕСТЕ",color=Muted,letterSpacing=2.sp,fontSize=9.sp)
                            }
                        }
                        Spacer(Modifier.height(if(compact)24.dp else 34.dp))
                        Text(if(registering)"Ваш кинозал начинается здесь" else "Вечер лучше вместе",fontSize=29.sp,lineHeight=35.sp,color=TextPrimary)
                        Spacer(Modifier.height(8.dp))
                        Text(if(registering)"Создайте аккаунт, чтобы собирать друзей в одной комнате." else "Войдите в Roomly и продолжайте смотреть вместе.",fontSize=14.sp,lineHeight=21.sp,color=Muted)
                        Spacer(Modifier.height(22.dp))
                        Surface(color=Panel,shape=RoundedCornerShape(28.dp),border=androidx.compose.foundation.BorderStroke(1.dp,Hairline),modifier=Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                Row(horizontalArrangement=Arrangement.spacedBy(6.dp),modifier=Modifier.fillMaxWidth()) {
                                    Surface(color=if(!registering)Cherry.copy(alpha=.20f) else Color.Transparent,shape=RoundedCornerShape(12.dp),modifier=Modifier.weight(1f)) {
                                        TextButton(onClick={registering=false},modifier=Modifier.fillMaxWidth()) { Text("Вход",color=if(!registering)CherryLight else Muted) }
                                    }
                                    Surface(color=if(registering)Cherry.copy(alpha=.20f) else Color.Transparent,shape=RoundedCornerShape(12.dp),modifier=Modifier.weight(1f)) {
                                        TextButton(onClick={registering=true},modifier=Modifier.fillMaxWidth()) { Text("Регистрация",color=if(registering)CherryLight else Muted) }
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Field(if(registering)"Email" else "Email или имя пользователя",login){login=it}
                                if(registering) {
                                    Field("Имя пользователя",username){username=it}
                                    Field("Как к вам обращаться",display){display=it}
                                }
                                Field("Пароль · минимум 10 символов",password,true){password=it}
                                if(registering) {
                                    Field("Повторите пароль",repeatPassword,true){repeatPassword=it}
                                    Spacer(Modifier.height(6.dp))
                                    Text("Подтвердите, что вы не робот",color=Muted,fontSize=13.sp)
                                    key(captchaEpoch) {
                                        TurnstileCaptcha(onToken={captchaToken=it},modifier=Modifier.fillMaxWidth())
                                    }
                                }
                                if(error.isNotBlank()) {
                                    Surface(color=Color(0xFF3A2029),shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth()) {
                                        Text(error,color=Color(0xFFF2A0A8),fontSize=13.sp,modifier=Modifier.padding(12.dp))
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Button(enabled=!busy && login.isNotBlank()&&password.isNotBlank()&&
                                    (!registering||(username.isNotBlank()&&display.isNotBlank()&&
                                        repeatPassword==password&&captchaToken.isNotBlank())),
                                    onClick={
                                        busy=true;error=""
                                        scope.launch {
                                            if(registering) {
                                                runCatching { withContext(Dispatchers.IO){
                                                    api.register(login,username,password,display,captchaToken)
                                                }}.onSuccess{session=it}.onFailure{error=it.message?:"Ошибка"}
                                                captchaToken=""
                                                captchaEpoch++
                                            } else {
                                                runCatching { withContext(Dispatchers.IO){api.auth(login,password)} }
                                                    .onSuccess{session=it}.onFailure{error=it.message?:"Ошибка"}
                                            }
                                            busy=false
                                        }
                                    },modifier=Modifier.fillMaxWidth().height(54.dp),shape=RoundedCornerShape(16.dp)) {
                                    Text(if(busy)"Подождите…" else if(registering)"Создать аккаунт" else "Войти в Roomly",fontSize=15.sp)
                                }
                                Text(if(registering)"Email нужен для аккаунта, подтверждать его не требуется. CAPTCHA защищает регистрацию от автоматических запросов." else "Ваши комнаты и просмотр синхронизируются между устройствами.",color=Muted,fontSize=11.sp,lineHeight=16.sp)
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        Text("СМОТРИТЕ ВМЕСТЕ. БУДЬТЕ РЯДОМ.",color=Muted.copy(alpha=.72f),fontSize=9.sp,letterSpacing=1.6.sp)
                    }
                }
            } else if(selected==null) {
                Column(Modifier.fillMaxSize().padding(horizontal=20.dp)) {
                    Spacer(Modifier.height(32.dp));Text("ROOMLY",color=Muted,letterSpacing=5.sp)
                    Text("Привет, "+session!!.username,fontSize=28.sp,color=Color.White)
                    Row(verticalAlignment=Alignment.CenterVertically){Text("Ваши комнаты",fontSize=20.sp,modifier=Modifier.weight(1f));TextButton(onClick={
                        scope.launch{busy=true;runCatching{withContext(Dispatchers.IO){api.rooms(session!!.token)}}.onSuccess{rooms=it}.onFailure{error=it.message?:"Ошибка"};busy=false}
                    }){Text("Обновить")}}
                    if(error.isNotBlank())Text(error,color=Color(0xFFF2A0A8))
                    LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                        items(rooms,key={it.id}){room->Surface(color=Panel,shape=RoundedCornerShape(20.dp),border=androidx.compose.foundation.BorderStroke(1.dp,Hairline),onClick={selected=room;playback=room.playback;position=room.position;playbackRevision=room.revision}){
                            Column(Modifier.fillMaxWidth().padding(16.dp)){Text(room.name,fontSize=18.sp);Text(room.provider+" · "+room.playback+" · "+room.id,fontSize=11.sp,color=Muted)}
                        }}
                        item {
                            Spacer(Modifier.height(12.dp));Text("Создать комнату",fontSize=20.sp)
                            Field("Название",roomName){roomName=it};Field("Источник: youtube / vk",provider){provider=it};Field("ID видео или ссылка",video){video=it}
                            Button(enabled=!busy&&roomName.isNotBlank()&&video.isNotBlank(),onClick={
                                scope.launch{busy=true;error="";runCatching{withContext(Dispatchers.IO){api.create(session!!.token,roomName,provider,video)}}
                                    .onSuccess{rooms=rooms+it;selected=it}.onFailure{error=it.message?:"Ошибка"};busy=false}
                            },modifier=Modifier.fillMaxWidth()){Text("Создать публичную комнату")}
                            Spacer(Modifier.height(12.dp));Text("Вступить в публичную комнату",fontSize=18.sp)
                            Field("UUID комнаты",joinId){joinId=it}
                            OutlinedButton(enabled=!busy&&joinId.isNotBlank(),onClick={
                                scope.launch{busy=true;error="";runCatching{withContext(Dispatchers.IO){api.join(session!!.token,joinId.trim());api.rooms(session!!.token)}}
                                    .onSuccess{list->rooms=list;selected=list.find{it.id==joinId.trim()};if(selected==null)error="Комната не найдена в списке"}
                                    .onFailure{error=it.message?:"Ошибка"};busy=false}
                            },modifier=Modifier.fillMaxWidth()){Text("Присоединиться")}
                            Spacer(Modifier.height(24.dp))
                        }
                    }
                }
            } else {
                val room=selected!!
                val currentSession=session!!
                val currentApi=api
                LaunchedEffect(room.id,currentSession.token) {
                    socket?.close(1000,"switch room")
                    socket=currentApi.socket(currentSession.token,room.id){event->
                        val snap=event.optJSONObject("snapshot")
                        if(snap!=null){playback=snap.optString("playback_state","paused");position=snap.optLong("position_ms");playbackRevision=snap.optLong("revision")}
                        if(event.optString("type")=="error")error=event.optString("message")
                    }
                }
                Column(Modifier.fillMaxSize().padding(22.dp)) {
                    TextButton(onClick={socket?.close(1000,"back");socket=null;selected=null}){Text("← Все комнаты",color=Muted)}
                    Spacer(Modifier.height(20.dp));Text("ROOM",color=Muted,letterSpacing=4.sp)
                    Text(room.name,fontSize=28.sp);Text(room.provider+" · "+room.videoId,color=Muted)
                    Spacer(Modifier.height(18.dp))
                    if(room.provider=="youtube") YouTubePlayer(room.videoId,playback,position,playbackRevision)
                    else Text("Для этого источника пока нет встроенного плеера.",color=Muted)
                    Spacer(Modifier.height(18.dp))
                    Surface(color=Panel,shape=RoundedCornerShape(24.dp),modifier=Modifier.fillMaxWidth()){
                        Column(Modifier.padding(20.dp)){
                            Text(if(playback=="playing")"Воспроизведение" else "На паузе",fontSize=20.sp)
                            Text("Позиция: "+(position/1000)+" сек",color=Muted)
                            Spacer(Modifier.height(16.dp))
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                Button(onClick={socket?.send(JSONObject().put("type","play").put("position_ms",position).put("command_id",UUID.randomUUID().toString()).toString())},modifier=Modifier.weight(1f)){Text("Play")}
                                OutlinedButton(onClick={socket?.send(JSONObject().put("type","pause").put("position_ms",position).put("command_id",UUID.randomUUID().toString()).toString())},modifier=Modifier.weight(1f)){Text("Pause")}
                            }
                            OutlinedButton(onClick={socket?.send(JSONObject().put("type","seek").put("position_ms",position+10000).put("command_id",UUID.randomUUID().toString()).toString())},modifier=Modifier.fillMaxWidth()){Text("+10 секунд")}
                        }
                    }
                    if(error.isNotBlank())Text(error,color=Color(0xFFFF8A80))
                    Spacer(Modifier.height(16.dp));Text("Синхронизация работает через сервер. Откройте комнату на втором устройстве и используйте общие кнопки управления.",color=Muted)
                }
            }
        }
    }
}
private class TurnstileBridge(private val onToken:(String)->Unit) {
    @JavascriptInterface
    fun onToken(token:String) {
        Handler(Looper.getMainLooper()).post { onToken(token) }
    }
}

@Composable
private fun TurnstileCaptcha(onToken:(String)->Unit,modifier:Modifier=Modifier) {
    AndroidView(
        modifier=modifier.height(170.dp),
        factory={context->
            WebView(context).apply {
                settings.javaScriptEnabled=true
                settings.domStorageEnabled=true
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                addJavascriptInterface(TurnstileBridge(onToken),"RoomlyCaptcha")
                webViewClient=WebViewClient()
                val html="""
                    <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
                    <style>html,body{margin:0;padding:0;background:transparent;overflow:hidden;color-scheme:dark}</style>
                    <script src="https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit" async defer></script>
                    </head><body><div id="roomly-turnstile"></div>
                    <script>
                    window.onload=function(){
                      var timer=setInterval(function(){
                        if(window.turnstile){
                          clearInterval(timer);
                          window.turnstile.render('#roomly-turnstile',{
                            sitekey:'${BuildConfig.TURNSTILE_SITE_KEY}',
                            theme:'dark',
                            callback:function(token){RoomlyCaptcha.onToken(token);},
                            'expired-callback':function(){RoomlyCaptcha.onToken('');},
                            'error-callback':function(){RoomlyCaptcha.onToken('');}
                          });
                        }
                      },100);
                    };
                    </script></body></html>
                """.trimIndent()
                loadDataWithBaseURL("https://film.tendercheck.pro/",html,"text/html","UTF-8",null)
            }
        }
    )
}

@Composable
private fun Field(label:String,value:String,secret:Boolean=false,onValue:(String)->Unit) {
    OutlinedTextField(value=value,onValueChange=onValue,label={Text(label)},singleLine=true,shape=RoundedCornerShape(15.dp),
        modifier=Modifier.fillMaxWidth().padding(vertical=4.dp),
        colors=OutlinedTextFieldDefaults.colors(focusedBorderColor=CherryLight,unfocusedBorderColor=Hairline,focusedLabelColor=CherryLight,unfocusedLabelColor=Muted,cursorColor=CherryLight,focusedTextColor=TextPrimary,unfocusedTextColor=TextPrimary,focusedContainerColor=PanelElevated,unfocusedContainerColor=PanelElevated),
        visualTransformation=if(secret)androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
}


private fun youtubeVideoId(input:String):String? {
    val value=input.trim()
    if(value.matches(Regex("[A-Za-z0-9_-]{11}"))) return value
    return Regex("(?:youtu\\.be/|youtube\\.com/(?:watch\\?v=|embed/|shorts/))([A-Za-z0-9_-]{11})")
        .find(value)?.groupValues?.getOrNull(1)
}
@Composable
private fun YouTubePlayer(video:String,playback:String,position:Long,revision:Long) {
    val id=youtubeVideoId(video)
    if(id==null) {
        Text("Укажите YouTube video ID или ссылку на видео.",color=Muted)
        return
    }
    var appliedRevision by remember(id){mutableLongStateOf(-1L)}
    AndroidView(
        modifier=Modifier.fillMaxWidth().height(220.dp),
        factory={context->
            WebView(context).apply {
                settings.javaScriptEnabled=true
                settings.domStorageEnabled=true
                settings.mediaPlaybackRequiresUserGesture=false
                webViewClient=WebViewClient()
                val html="""
                    <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
                    <style>html,body{margin:0;padding:0;background:#000;width:100%;height:100%;overflow:hidden}
                    iframe{width:100%;height:100%;border:0}</style></head><body>
                    <iframe id="roomly-player" src="https://www.youtube.com/embed/$id?enablejsapi=1&playsinline=1&controls=0&rel=0&origin=https://roomly.app"
                    allow="autoplay; encrypted-media; picture-in-picture" allowfullscreen></iframe>
                    </body></html>
                """.trimIndent()
                loadDataWithBaseURL("https://roomly.app/",html,"text/html","UTF-8",null)
            }
        },
        update={webView->
            if(revision!=appliedRevision) {
                appliedRevision=revision
                val command=if(playback=="playing")"playVideo" else "pauseVideo"
                val seconds=position.toDouble()/1000.0
                val js="""(function(){var f=document.getElementById('roomly-player');if(!f)return;var w=f.contentWindow;w.postMessage(JSON.stringify({event:'command',func:'$command',args:[]}),'*');w.postMessage(JSON.stringify({event:'command',func:'seekTo',args:[$seconds,true]}),'*');})();"""
                webView.evaluateJavascript(js,null)
            }
        }
    )
}
