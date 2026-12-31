package com.gg.generadorfish

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.View
import android.widget.*
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("generador_fish", Context.MODE_PRIVATE) }
    private lateinit var estado: TextView
    private var reproductor: MediaPlayer? = null
    private var ultimoAudio: File? = null
    private var ultimaImagen: File? = null
    private var modeloPago = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }
        raiz.addView(TextView(this).apply { text = "Generador Fish, versión 1.0"; textSize = 24f })
        raiz.addView(TextView(this).apply {
            text = "Genera audio con voces de Fish Audio usando tu propia clave API, e imágenes desde texto. Tu clave se guarda solo en tu teléfono."
            textSize = 17f
        })
        estado = TextView(this).apply {
            text = "Pega tu clave API de Fish Audio, escribe un texto y genera el audio."
            textSize = 18f
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        raiz.addView(estado)

        val campoClave = EditText(this).apply {
            hint = "Tu clave API de Fish Audio"
            textSize = 18f; minHeight = 120
            setText(prefs.getString("api_key", ""))
        }
        raiz.addView(campoClave)
        val campoVoz = EditText(this).apply {
            hint = "ID de la voz, opcional. Déjalo vacío para la voz por defecto"
            textSize = 18f; minHeight = 120
            setText(prefs.getString("voice_id", ""))
        }
        raiz.addView(campoVoz)
        val campoTexto = EditText(this).apply {
            hint = "Texto para convertir en audio, o descripción de la imagen"
            textSize = 18f; minHeight = 180
        }
        raiz.addView(campoTexto)

        fun boton(texto: String, accion: () -> Unit): Button {
            val b = Button(this).apply {
                text = texto; textSize = 19f; minHeight = 140
                setOnClickListener { accion() }
            }
            raiz.addView(b)
            return b
        }

        val botonModelo = boton("Modelo actual: gratuito s3-pro-free. Toca para cambiar") {}
        botonModelo.setOnClickListener {
            modeloPago = !modeloPago
            botonModelo.text = if (modeloPago) "Modelo actual: de pago s3-pro. Toca para cambiar" else "Modelo actual: gratuito s3-pro-free. Toca para cambiar"
            decir(if (modeloPago) "Modelo de pago elegido. Necesitas saldo en tu cuenta de Fish Audio." else "Modelo gratuito elegido.")
        }

        boton("Generar audio con Fish Audio") {
            val clave = campoClave.text.toString().trim()
            val texto = campoTexto.text.toString().trim()
            if (clave.isEmpty()) { decir("Primero pega tu clave API de Fish Audio."); return@boton }
            if (texto.isEmpty()) { decir("Escribe el texto que quieres escuchar."); return@boton }
            prefs.edit().putString("api_key", clave).putString("voice_id", campoVoz.text.toString().trim()).apply()
            generarAudio(clave, campoVoz.text.toString().trim(), texto)
        }
        boton("Escuchar el último audio") {
            val f = ultimoAudio
            if (f == null || !f.exists()) decir("Todavía no has generado ningún audio.")
            else reproducir(f)
        }
        boton("Guardar el último audio en Descargas") {
            val f = ultimoAudio
            if (f == null || !f.exists()) decir("Todavía no has generado ningún audio.")
            else guardar(f, "audio-fish-${System.currentTimeMillis()}.mp3", "audio/mpeg")
        }
        boton("Generar imagen desde el texto") {
            val texto = campoTexto.text.toString().trim()
            if (texto.isEmpty()) { decir("Escribe la descripción de la imagen."); return@boton }
            generarImagen(texto)
        }
        boton("Guardar la última imagen en Descargas") {
            val f = ultimaImagen
            if (f == null || !f.exists()) decir("Todavía no has generado ninguna imagen.")
            else guardar(f, "imagen-${System.currentTimeMillis()}.jpg", "image/jpeg")
        }
        setContentView(ScrollView(this).apply { addView(raiz) })
    }

    private fun decir(t: String) { runOnUiThread { estado.text = t } }

    private fun generarAudio(clave: String, vozId: String, texto: String) {
        decir("Generando audio con Fish Audio, espera un momento.")
        thread {
            try {
                val con = URL("https://api.fish.audio/v1/tts").openConnection() as HttpURLConnection
                con.requestMethod = "POST"
                con.connectTimeout = 20000
                con.readTimeout = 120000
                con.setRequestProperty("Authorization", "Bearer $clave")
                con.setRequestProperty("Content-Type", "application/json")
                con.setRequestProperty("model", if (modeloPago) "s3-pro" else "s3-pro-free")
                val cuerpo = JSONObject().put("text", texto).put("format", "mp3")
                if (vozId.isNotEmpty()) cuerpo.put("reference_id", vozId)
                con.doOutput = true
                con.outputStream.use { it.write(cuerpo.toString().toByteArray(Charsets.UTF_8)) }
                val codigo = con.responseCode
                if (codigo == 200) {
                    val destino = File(filesDir, "ultimo-audio.mp3")
                    con.inputStream.use { entrada -> destino.outputStream().use { entrada.copyTo(it) } }
                    ultimoAudio = destino
                    decir("Audio generado. Suena ahora.")
                    runOnUiThread { reproducir(destino) }
                } else {
                    val error = con.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                    decir(when (codigo) {
                        401 -> "Fish Audio rechazó tu clave API. Revisa que la copiaste completa."
                        402 -> "Tu cuenta de Fish Audio no tiene saldo para el modelo de pago. Usa el modelo gratuito o recarga saldo."
                        else -> "Fish Audio respondió con error $codigo. $error"
                    })
                }
            } catch (e: Exception) {
                decir("No pude conectar con Fish Audio. Revisa tu internet. Error: ${e.message}")
            }
        }
    }

    private fun generarImagen(descripcion: String) {
        decir("Generando imagen, puede tardar un poco.")
        thread {
            try {
                val url = "https://image.pollinations.ai/prompt/" + URLEncoder.encode(descripcion, "UTF-8") + "?width=1024&height=1024"
                val con = URL(url).openConnection() as HttpURLConnection
                con.connectTimeout = 20000
                con.readTimeout = 180000
                con.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126 Mobile Safari/537.36")
                if (con.responseCode == 200) {
                    val destino = File(filesDir, "ultima-imagen.jpg")
                    con.inputStream.use { entrada -> destino.outputStream().use { entrada.copyTo(it) } }
                    val bmp = BitmapFactory.decodeFile(destino.absolutePath)
                    if (bmp != null) {
                        ultimaImagen = destino
                        decir("Imagen generada y guardada en la aplicación. Toca Guardar la última imagen en Descargas para pasarla a tu galería de descargas.")
                    } else decir("El servicio de imágenes no devolvió una imagen válida. Inténtalo otra vez.")
                } else decir("El servicio de imágenes respondió con error ${con.responseCode}. Inténtalo otra vez en un momento.")
            } catch (e: Exception) {
                decir("No pude generar la imagen. Revisa tu internet. Error: ${e.message}")
            }
        }
    }

    private fun reproducir(f: File) {
        try {
            reproductor?.release()
            reproductor = MediaPlayer().apply {
                setDataSource(f.absolutePath)
                prepare(); start()
            }
        } catch (e: Exception) {
            decir("No se pudo reproducir el audio.")
        }
    }

    private fun guardar(f: File, nombre: String, tipo: String) {
        try {
            val valores = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, nombre)
                put(MediaStore.Downloads.MIME_TYPE, tipo)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Generador Fish")
            }
            val uri: Uri? = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, valores)
            if (uri == null) { decir("No se pudo guardar en Descargas."); return }
            contentResolver.openOutputStream(uri)?.use { salida -> f.inputStream().use { it.copyTo(salida) } }
            decir("Guardado en Descargas, en la carpeta Generador Fish, con el nombre $nombre.")
        } catch (e: Exception) {
            decir("No se pudo guardar. Error: ${e.message}")
        }
    }
}
