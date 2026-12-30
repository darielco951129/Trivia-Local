package local.trivia
import android.annotation.SuppressLint
import android.app.*
import android.bluetooth.*
import android.content.*
import android.widget.*
import java.io.*
import java.util.UUID
import kotlin.concurrent.thread

// Bluetooth solo transporta las peticiones /api/; las reglas siguen en Server.
@SuppressLint("MissingPermission")
object Bt {
    private val SERVICE = UUID.fromString("7b0c6f0e-52a1-4c0b-9d0e-3a2f6c1b8e41")
    private var listener: BluetoothServerSocket? = null
    private var device: BluetoothDevice? = null
    private var link: BluetoothSocket? = null
    private var proxy: Server? = null

    private fun write(o: OutputStream, b: ByteArray) { DataOutputStream(o).apply { writeInt(b.size); write(b); flush() } }
    private fun read(i: InputStream, max: Int): ByteArray {
        val d = DataInputStream(i); val n = d.readInt()
        if (n !in 1..max) throw IOException("Mensaje no válido")
        return ByteArray(n).also { d.readFully(it) }
    }

    fun listen(adapter: BluetoothAdapter, server: Server) {
        runCatching { listener?.close() }
        val l = adapter.listenUsingInsecureRfcommWithServiceRecord("TriviaLocal", SERVICE)
        listener = l
        thread {
            runCatching {
                while (true) {
                    val s = l.accept()
                    thread {
                        runCatching { while (true) write(s.outputStream, server.respond(ByteArrayInputStream(read(s.inputStream, 110000)), true)) }
                        runCatching { s.close() }
                    }
                }
            }
        }
    }

    @Synchronized private fun connect() {
        if (link != null) return
        val s = device!!.createInsecureRfcommSocketToServiceRecord(SERVICE)
        try { s.connect() } catch (e: IOException) { s.close(); throw e }
        link = s
    }
    @Synchronized private fun send(request: ByteArray): ByteArray {
        connect()
        val s = link!!
        // Cierra un enlace colgado para poder reconectar.
        val timer = java.util.Timer()
        timer.schedule(object : java.util.TimerTask() { override fun run() { runCatching { s.close() } } }, 8000L)
        try { write(s.outputStream, request); return read(s.inputStream, 2000000) }
        catch (e: IOException) { runCatching { s.close() }; link = null; throw e }
        finally { timer.cancel() }
    }
    @Synchronized private fun use(d: BluetoothDevice) { runCatching { link?.close() }; link = null; device = d }

    fun pick(activity: Activity, adapter: BluetoothAdapter, ready: () -> Unit) {
        val found = ArrayList<BluetoothDevice>()
        val names = ArrayAdapter<String>(activity, android.R.layout.simple_list_item_1)
        fun add(d: BluetoothDevice) { if (d !in found) { found.add(d); names.add(d.name ?: d.address) } }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                @Suppress("DEPRECATION")
                i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)?.let { add(it) }
            }
        }
        activity.registerReceiver(receiver, IntentFilter(BluetoothDevice.ACTION_FOUND))
        adapter.bondedDevices.forEach { add(it) }
        adapter.startDiscovery()
        AlertDialog.Builder(activity).setTitle("Buscando al anfitrión…")
            .setAdapter(names) { _, n ->
                adapter.cancelDiscovery()
                Toast.makeText(activity, "Conectando…", Toast.LENGTH_SHORT).show()
                thread {
                    val result = runCatching {
                        use(found[n]); connect()
                        if (proxy == null) proxy = Server(activity.applicationContext, 5001) { send(it) }
                    }
                    activity.runOnUiThread {
                        result.onSuccess { ready() }.onFailure { Toast.makeText(activity, "No se pudo conectar. ¿El anfitrión creó la sala?", Toast.LENGTH_LONG).show() }
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .setOnDismissListener { adapter.cancelDiscovery(); activity.unregisterReceiver(receiver) }
            .show()
    }
}
