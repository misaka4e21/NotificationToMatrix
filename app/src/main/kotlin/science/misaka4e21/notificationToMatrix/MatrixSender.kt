package science.misaka4e21.notificationToMatrix

import android.util.Log
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.engine.okhttp.OkHttpConfig
import io.ktor.client.engine.okhttp.OkHttpEngine
import io.ktor.http.Url
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import net.folivo.trixnity.clientserverapi.client.MatrixClientServerApiClientImpl
import net.folivo.trixnity.core.model.RoomId
import net.folivo.trixnity.core.model.events.m.room.RoomMessageEventContent

class MatrixSender(
    private val token: String,
    private val hostname: String,
    private val room: String
) {
    fun sendMsg(text: String) {
        Log.d("matrix", "sb %s".format(text))
        runBlocking {
            launch {
                val client = MatrixClientServerApiClientImpl(
                    baseUrl = Url("https://%s".format(hostname)),
                    httpClientEngine = HttpClient(OkHttp) {
                        engine {
                            config {
                                followRedirects(true)
                            }
                        }
                    }.engine
                ).apply {
                    accessToken.value = token
                }
                client.room.sendMessageEvent(
                    RoomId(room, hostname),
                    RoomMessageEventContent.TextBased.Text(text)
                ).onSuccess {
                    Log.d("matrix", text)
                }.onFailure { exception ->
                    Log.d("matrix", exception.stackTraceToString())
                }
                client.close()
            }
        }
    }
}