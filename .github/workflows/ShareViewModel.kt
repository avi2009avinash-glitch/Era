package com.example.aeroplane

import android.app.Application
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.*
import kotlin.concurrent.thread

enum class Screen { HOME, SEARCH, TRANSFER }

data class FileItem(val name: String, val size: Long, val done: Long = 0, val status: String = "Waiting")

class ShareViewModel(app: Application) : AndroidViewModel(app) {
    private val client = Nearby.getConnectionsClient(app)
    private val serviceId = "com.example.aeroplane"
    private val myName = Build.MODEL

    var screen by mutableStateOf(Screen.HOME)
    var sending by mutableStateOf(false)
    var message by mutableStateOf("")
    var connectedTo by mutableStateOf<String?>(null)
    var connectCount by mutableStateOf(0)
    /** endpoint id to code, waiting for the user to accept */
    var pending by mutableStateOf<Triple<String, String, String>?>(null)
    val devices = mutableStateMapOf<String, String>()
    val files = mutableStateListOf<FileItem>()
    val recent = mutableStateListOf<String>()
    var totalBytes by mutableStateOf(0L)
    var startedAt by mutableStateOf(0L)

    private var picked: List<Uri> = emptyList()
    private var endpoint: String? = null
    private val indexById = HashMap<Long, Int>()
    private val incoming = HashMap<Long, Payload>()
    private val names = HashMap<Long, String>()

    fun startSending(uris: List<Uri>) {
        if (uris.isEmpty()) return
        reset()
        picked = uris
        sending = true
        screen = Screen.SEARCH
        message = "Pakkathula irukka phone-a theduren..."
        client.startDiscovery(
            serviceId, discovery,
            DiscoveryOptions.Builder().setStrategy(Strategy.P2P_POINT_TO_POINT).build()
        ).addOnFailureListener { message = "Search aagala: ${it.message}" }
    }

    fun startReceiving() {
        reset()
        sending = false
        screen = Screen.SEARCH
        message = "Unga phone peru: $myName\nSender connect aaga wait panren..."
        client.startAdvertising(
            myName, serviceId, lifecycle,
            AdvertisingOptions.Builder().setStrategy(Strategy.P2P_POINT_TO_POINT).build()
        ).addOnFailureListener { message = "Receive start aagala: ${it.message}" }
    }

    fun connect(id: String) {
        client.requestConnection(myName, id, lifecycle)
            .addOnFailureListener { message = "Connect aagala: ${it.message}" }
    }

    fun answer(accept: Boolean) {
        val id = pending?.first ?: return
        if (accept) client.acceptConnection(id, payloads) else client.rejectConnection(id)
        pending = null
    }

    fun reset() {
        client.stopDiscovery()
        client.stopAdvertising()
        client.stopAllEndpoints()
        endpoint = null
        connectedTo = null
        pending = null
        devices.clear()
        files.clear()
        indexById.clear()
        incoming.clear()
        names.clear()
        totalBytes = 0
        startedAt = 0
        screen = Screen.HOME
    }

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(id: String, info: DiscoveredEndpointInfo) {
            devices[id] = info.endpointName
        }

        override fun onEndpointLost(id: String) {
            devices.remove(id)
        }
    }

    private val lifecycle = object : ConnectionLifecycleCallback() {
        private val peers = HashMap<String, String>()

        override fun onConnectionInitiated(id: String, info: ConnectionInfo) {
            peers[id] = info.endpointName
            pending = Triple(id, info.endpointName, info.authenticationDigits)
        }

        override fun onConnectionResult(id: String, result: ConnectionResolution) {
            pending = null
            if (!result.status.isSuccess) {
                message = "Connection reject aayiduchu"
                return
            }
            client.stopDiscovery()
            client.stopAdvertising()
            endpoint = id
            connectedTo = peers[id]
            connectCount++
            screen = Screen.TRANSFER
            if (sending) sendAll(id)
        }

        override fun onDisconnected(id: String) {
            endpoint = null
            connectedTo = null
            for (i in files.indices) {
                if (files[i].status != "Done") files[i] = files[i].copy(status = "Stopped")
            }
        }
    }

    private fun sendAll(id: String) {
        val resolver = getApplication<Application>().contentResolver
        val ready = picked.mapNotNull { uri ->
            runCatching {
                var name = "file"
                var size = 0L
                resolver.query(uri, null, null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        name = c.getString(c.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
                        size = c.getLong(c.getColumnIndexOrThrow(OpenableColumns.SIZE))
                    }
                }
                val pfd = resolver.openFileDescriptor(uri, "r")!!
                Triple(Payload.fromFile(pfd), name, size)
            }.getOrNull()
        }
        totalBytes = ready.sumOf { it.third }
        startedAt = SystemClock.elapsedRealtime()
        client.sendPayload(id, Payload.fromBytes("T|$totalBytes".toByteArray()))
        ready.forEach { (payload, name, size) ->
            indexById[payload.id] = files.size
            files.add(FileItem(name, size))
            client.sendPayload(id, Payload.fromBytes("F|${payload.id}|$size|$name".toByteArray()))
            client.sendPayload(id, payload)
        }
    }

    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(id: String, payload: Payload) {
            if (payload.type == Payload.Type.FILE) {
                incoming[payload.id] = payload
                return
            }
            val parts = String(payload.asBytes() ?: return).split("|", limit = 4)
            if (parts[0] == "T") {
                totalBytes = parts[1].toLong()
                startedAt = SystemClock.elapsedRealtime()
            } else if (parts[0] == "F") {
                val fileId = parts[1].toLong()
                names[fileId] = parts[3]
                indexById[fileId] = files.size
                files.add(FileItem(parts[3], parts[2].toLong()))
            }
        }

        override fun onPayloadTransferUpdate(id: String, update: PayloadTransferUpdate) {
            val i = indexById[update.payloadId] ?: return
            if (i >= files.size) return
            when (update.status) {
                PayloadTransferUpdate.Status.IN_PROGRESS ->
                    files[i] = files[i].copy(done = update.bytesTransferred, status = if (sending) "Sending" else "Receiving")

                PayloadTransferUpdate.Status.SUCCESS -> {
                    files[i] = files[i].copy(done = files[i].size, status = "Done")
                    recent.add(0, (if (sending) "Sent: " else "Received: ") + files[i].name)
                    if (!sending) incoming.remove(update.payloadId)?.let { save(it, names[update.payloadId] ?: "file") }
                }

                else -> files[i] = files[i].copy(status = "Failed")
            }
        }
    }

    /** Copies a received file into Download/Aeroplane. */
    private fun save(payload: Payload, rawName: String) {
        val source = payload.asFile()?.asUri() ?: return
        val resolver = getApplication<Application>().contentResolver
        val name = rawName.substringAfterLast('/').ifBlank { "file" }
        thread {
            runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Aeroplane")
                }
                val target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
                resolver.openInputStream(source)!!.use { input ->
                    resolver.openOutputStream(target)!!.use { output -> input.copyTo(output) }
                }
                runCatching { resolver.delete(source, null, null) }
            }.onFailure { error ->
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    recent.add(0, "Save aagala: $name (${error.message})")
                }
            }
        }
    }

    override fun onCleared() {
        client.stopAllEndpoints()
    }
}
