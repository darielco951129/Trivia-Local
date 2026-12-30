package local.trivia
import android.app.*
import android.content.Intent
import android.graphics.*
import android.os.Bundle
import android.webkit.*
import android.widget.*
import java.io.File
import java.net.NetworkInterface

class MainActivity : Activity() {
    private lateinit var web: WebView
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        web = WebView(this).apply { settings.javaScriptEnabled = true; settings.domStorageEnabled = true; webViewClient = WebViewClient() }
        val bar = LinearLayout(this)
        fun button(t: String, f: () -> Unit) = bar.addView(Button(this).apply { text = t; setOnClickListener { f() } }, LinearLayout.LayoutParams(0, -2, 1f))
        button("Invitar") { invite() }
        button("Importar") { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1) }
        button("Inicio") { choose() }
        setContentView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true; addView(bar); addView(web, -1, -1) })
        choose()
    }
    private var bluetooth = false
    private var pending: (() -> Unit)? = null
    private val adapter get() = getSystemService(android.bluetooth.BluetoothManager::class.java).adapter
    private fun withPermissions(host: Boolean, f: () -> Unit) {
        if (adapter == null) return toast("Este teléfono no tiene Bluetooth")
        val need = if (android.os.Build.VERSION.SDK_INT >= 31)
            arrayOf("android.permission.BLUETOOTH_CONNECT", if (host) "android.permission.BLUETOOTH_ADVERTISE" else "android.permission.BLUETOOTH_SCAN")
        else if (host) emptyArray() else arrayOf("android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION")
        pending = f
        if (need.all { checkSelfPermission(it) == 0 }) f() else requestPermissions(need, 3)
    }
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) {
        if (r.isNotEmpty() && r.all { it == 0 }) pending?.invoke() else toast("Permiso necesario para Bluetooth")
    }
    private fun hostBluetooth(): Unit = withPermissions(true) {
        pending = {
            runCatching {
                Bt.listen(adapter, Hub.start(this))
                startForegroundService(Intent(this, HostService::class.java))
                bluetooth = true
                web.loadUrl("http://127.0.0.1:5000/")
            }.onFailure { toast("No se pudo crear: ${it.message}") }
        }
        startActivityForResult(Intent("android.bluetooth.adapter.action.REQUEST_DISCOVERABLE").putExtra("android.bluetooth.adapter.extra.DISCOVERABLE_DURATION", 300), 2)
    }
    private fun joinBluetooth(): Unit = withPermissions(false) {
        if (adapter.isEnabled) Bt.pick(this, adapter) { web.loadUrl("http://127.0.0.1:5001/") }
        else {
            pending = { joinBluetooth() }
            startActivityForResult(Intent("android.bluetooth.adapter.action.REQUEST_ENABLE"), 2)
        }
    }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun choose() {
        AlertDialog.Builder(this).setTitle("Trivia Local")
            .setItems(arrayOf("Crear partida · Wi-Fi", "Crear partida · Bluetooth", "Unirse · Wi-Fi", "Unirse · Bluetooth")) { _, i ->
                when (i) {
                    0 -> runCatching { Hub.start(this); startForegroundService(Intent(this, HostService::class.java)); bluetooth = false; web.loadUrl("http://127.0.0.1:5000/") }
                        .onFailure { toast("No se pudo iniciar: ${it.message}") }
                    1 -> hostBluetooth()
                    2 -> join()
                    else -> joinBluetooth()
                }
            }.show()
    }
    private fun join() {
        val e = EditText(this).apply { hint = "192.168.43.1" }
        AlertDialog.Builder(this).setTitle("Dirección del anfitrión").setView(e).setPositiveButton("Entrar") { _, _ ->
            val a = e.text.toString().trim().removePrefix("http://").substringBefore('/').substringBefore(':')
            web.loadUrl("http://$a:5000/")
        }.show()
    }
    private fun invite() {
        if (bluetooth) return hostBluetooth()
        val urls = NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.name.startsWith("rmnet") }
            .sortedByDescending { it.name.startsWith("wlan") || it.name.startsWith("ap") || it.name.startsWith("swlan") }
            .flatMap { it.inetAddresses.toList() }.filter { it.isSiteLocalAddress && it.address.size == 4 }.map { "http://${it.hostAddress}:5000" }
        if (urls.isEmpty()) return toast("Activa la zona Wi-Fi primero")
        val m = com.google.zxing.qrcode.QRCodeWriter().encode(urls[0], com.google.zxing.BarcodeFormat.QR_CODE, 600, 600)
        val bmp = Bitmap.createBitmap(600, 600, Bitmap.Config.RGB_565)
        for (x in 0 until 600) for (y in 0 until 600) bmp.setPixel(x, y, if (m.get(x, y)) Color.BLACK else Color.WHITE)
        AlertDialog.Builder(this).setTitle(urls.joinToString("\n")).setView(ImageView(this).apply { setImageBitmap(bmp); adjustViewBounds = true }).setPositiveButton("Cerrar", null).show()
    }
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        if (req == 2) { if (res != RESULT_CANCELED) pending?.invoke(); return }
        val uri = data?.data ?: return
        runCatching {
            val text = contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
            val n = parseQuestions(text).size
            val dir = File(filesDir, "preguntas").apply { mkdirs() }
            File(dir, "${text.hashCode()}.json").writeText(text)
            toast("Importadas $n preguntas")
        }.onFailure { toast("Archivo no válido: ${it.message}") }
    }
}
